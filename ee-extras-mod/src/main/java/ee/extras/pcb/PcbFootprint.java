package ee.extras.pcb;

import java.util.Arrays;
import net.minecraft.nbt.CompoundTag;

/** Монтажная площадь корпуса и выводы. Якорь — левый верхний угол повёрнутого корпуса. */
final class PcbFootprint {
    static final String ERROR = "Корпус пересекает край, вырез, дорожку или другой модуль";
    private PcbFootprint() {}

    static int baseWidth(int definition) { return PcbModules.get(definition).width(); }
    static int baseHeight(int definition) { return PcbModules.get(definition).height(); }
    static int width(int definition) {
        return PcbWiring.vertical(definition) ? baseHeight(definition) : baseWidth(definition);
    }
    static int height(int definition) {
        return PcbWiring.vertical(definition) ? baseWidth(definition) : baseHeight(definition);
    }

    static boolean valid(int definition) {
        return PcbWiring.valid(definition);
    }

    static boolean contains(int anchor, int definition, int cell) {
        if (!valid(definition) || cell < 0 || cell >= PcbTopology.CELLS) return false;
        int x = cell % PcbTopology.SIZE - anchor % PcbTopology.SIZE;
        int y = cell / PcbTopology.SIZE - anchor / PcbTopology.SIZE;
        return x >= 0 && y >= 0 && x < width(definition) && y < height(definition);
    }

    static int owner(int[] definitions, int layer, int cell) {
        int start = layer * PcbTopology.CELLS;
        for (int i = start; i < Math.min(start + PcbTopology.CELLS, definitions.length); i++) {
            if (contains(i % PcbTopology.CELLS, definitions[i], cell)) return i;
        }
        return -1;
    }

    static int owner(CompoundTag tag, int layer, int cell) {
        return owner(tag.getIntArray(PcbWiring.KEY), layer, cell);
    }

    static boolean canPlace(CompoundTag tag, int layer, int anchor, int definition, int ignored) {
        if (!valid(definition) || layer != 0
                || anchor < 0 || anchor >= PcbTopology.CELLS) return false;
        int ax = anchor % PcbTopology.SIZE;
        int ay = anchor / PcbTopology.SIZE;
        if (ax + width(definition) > PcbTopology.SIZE || ay + height(definition) > PcbTopology.SIZE) return false;
        int[] definitions = tag.getIntArray(PcbWiring.KEY);
        if (PcbModules.get(definition).kind().supply()) {
            for (int i = 0; i < definitions.length; i++)
                if (i != ignored && valid(definitions[i]) && PcbModules.get(definitions[i]).kind().supply()) return false;
        }
        for (int y = 0; y < height(definition); y++) {
            for (int x = 0; x < width(definition); x++) {
                int cell = anchor + y * PcbTopology.SIZE + x;
                int value = PcbTopology.get(tag, layer, cell);
                int owner = owner(definitions, layer, cell);
                for (int otherLayer = 0; otherLayer < PcbTopology.level(tag); otherLayer++) {
                    int other = owner(definitions, otherLayer, cell);
                    if (other >= 0 && other != ignored) return false;
                }
                // BUS (PcbTopology.BUS) тоже не EMPTY — модуль не может перекрыть шину L3.
                if (PcbTopology.cut(tag, cell) || owner >= 0 && owner != ignored
                        || value != PcbTopology.EMPTY && !(ignored >= 0 && owner == ignored && value == PcbTopology.COMPONENT)) return false;
            }
        }
        return true;
    }

    /** Все выводы лежат за границей корпуса и поворачиваются вместе с ним. */
    static int pinCell(int anchor, int definition, int pin) {
        int w = baseWidth(definition);
        int h = baseHeight(definition);
        int x, y;
        if (PcbModules.get(definition).kind() == PcbCircuitDevice.Kind.CONNECTOR_8) {
            x=-1; y=pin;
        } else if (PcbModules.get(definition).kind() == PcbCircuitDevice.Kind.OPTOCOUPLER) {
            x=pin<2?-1:w; y=switch(pin){case 0,2 -> 0;case 1,3 -> 2;default -> 1;};
        } else if ((PcbModules.get(definition).sections() == 1 || PcbModules.get(definition).kind() == PcbCircuitDevice.Kind.SEVEN_SEGMENT) && PcbModules.get(definition).pins() > 5) {
            int[] point = ringPoint(w, h, pin, PcbModules.get(definition).pins());
            x = point[0]; y = point[1];
        } else {
            x = PcbModules.get(definition).sections() > 1 ? (pin % 2 == 0 ? -1 : w) : switch (pin) { case 0 -> -1; case 1, 4 -> w; default -> (w - 1) / 2; };
            y = PcbModules.get(definition).sections() > 1 ? pin / 2 : switch (pin) { case 2 -> -1; case 3 -> h; case 4 -> h - 1; default -> (h - 1) / 2; };
        }
        if (PcbWiring.mirrored(definition)) x = w - 1 - x;
        for (int r = 0; r < PcbWiring.rotation(definition); r++) {
            int nextX = h - 1 - y;
            y = x;
            x = nextX;
            int nextW = h;
            h = w;
            w = nextW;
        }
        x += anchor % PcbTopology.SIZE;
        y += anchor / PcbTopology.SIZE;
        return x < 0 || y < 0 || x >= PcbTopology.SIZE || y >= PcbTopology.SIZE
                ? -1 : anchor / PcbTopology.CELLS * PcbTopology.CELLS + y * PcbTopology.SIZE + x;
    }

    /** Плотные корпуса: все клетки внешнего периметра, включая углы, доступны выводам. */
    static int ringCell(int anchor,int w,int h,int rotation,int pin,int count) {
        int capacity=2*w+2*h+4;
        if (w<1 || h<1 || count<1 || count>capacity || pin<0 || pin>=count) return -1;
        int[] point=ringPoint(w,h,pin,count);
        int x=point[0],y=point[1];
        for (int r=0;r<rotation;r++) {
            int nextX=h-1-y; y=x; x=nextX;
            int nextWidth=h; h=w; w=nextWidth;
        }
        x+=anchor%PcbTopology.SIZE; y+=anchor/PcbTopology.SIZE;
        return x<0 || y<0 || x>=PcbTopology.SIZE || y>=PcbTopology.SIZE ? -1 : y*PcbTopology.SIZE+x;
    }

    private static int[] ringPoint(int w, int h, int pin, int count) {
        int slot=pin*(2*w+2*h+4)/count;
        int x,y;
        if (slot<w+2) { x=slot-1; y=-1; }
        else if ((slot-=w+2)<h+1) { x=w; y=slot; }
        else if ((slot-=h+1)<w+1) { x=w-1-slot; y=h; }
        else { slot-=w+1; x=-1; y=h-1-slot; }
        return new int[]{x,y};
    }

    static void rebuildPinCuts(CompoundTag tag) {
        byte[] edges = new byte[PcbTopology.CELLS * PcbTopology.MAX_LAYERS];
        int[] definitions = tag.getIntArray(PcbWiring.KEY);
        for (int index = 0; index < definitions.length; index++) {
            if (valid(definitions[index])) isolatePins(edges, index / PcbTopology.CELLS, index % PcbTopology.CELLS, definitions[index]);
        }
        tag.putByteArray(PcbTopology.PIN_EDGES, edges);
    }

    private static void isolatePins(byte[] edges, int layer, int anchor, int definition) {
        int count = PcbModules.get(definition).pins();
        for (int a = 0; a < count; a++) {
            int first = pinCell(anchor, definition, a);
            if (first < 0) continue;
            for (int b = a + 1; b < count; b++) {
                if (PcbModules.get(definition).kind() != PcbCircuitDevice.Kind.SEVEN_SEGMENT && PcbModules.get(definition).sections() > 1 && a / 2 == b / 2) continue;
                int second = pinCell(anchor, definition, b);
                // -1 means the pin lies outside the board, not a neighbouring contact.
                // Editing may leave a pin unwired; compilation still rejects that circuit.
                if (second < 0) continue;
                for (int direction = 0; direction < 4; direction++) {
                    if (PcbTopology.neighbor(first, direction) == second) {
                        edges[layer * PcbTopology.CELLS + first] |= (byte) (1 << direction);
                        edges[layer * PcbTopology.CELLS + second] |= (byte) (1 << (direction ^ 1));
                    }
                }
            }
        }
    }

    static boolean validate(CompoundTag tag) {
        int[] definitions = tag.getIntArray(PcbWiring.KEY);
        int supplies = 0;
        int[] occupied = new int[PcbTopology.CELLS];
        Arrays.fill(occupied, -1);
        for (int i = 0; i < definitions.length; i++) {
            int definition = definitions[i];
            if (definition == 0) continue;
            if (i >= PcbTopology.CELLS || !valid(definition)
                    || PcbWiring.minimumLevel(PcbWiring.type(definition)) > PcbTopology.level(tag)
                    || PcbTopology.get(tag, i / PcbTopology.CELLS, i % PcbTopology.CELLS) != PcbTopology.COMPONENT) return false;
            if (PcbModules.get(definition).kind().supply() && ++supplies > 1) return false;
            int anchor = i % PcbTopology.CELLS;
            if (anchor % PcbTopology.SIZE + width(definition) > PcbTopology.SIZE
                    || anchor / PcbTopology.SIZE + height(definition) > PcbTopology.SIZE) return false;
            for (int y = 0; y < height(definition); y++) {
                for (int x = 0; x < width(definition); x++) {
                    int index = i + y * PcbTopology.SIZE + x;
                    int cell = index % PcbTopology.CELLS;
                    // Корпус не может накрывать BUS: эти ячейки не EMPTY.
                    if (occupied[cell] >= 0 || PcbTopology.cut(tag, cell)
                            || index != i && PcbTopology.get(tag, index / PcbTopology.CELLS, cell) != PcbTopology.EMPTY) return false;
                    occupied[cell] = i;
                }
            }
        }
        return true;
    }
}
