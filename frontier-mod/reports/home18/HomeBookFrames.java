import java.nio.file.Path;
import javax.imageio.ImageIO;

/** Check the text region only. Buttons stayed sharp even with the double background blur. */
final class HomeBookFrames {
    // The stand rasterizes INK 0x312e26 as 0x302d26. Allow one level per channel,
    // keeping the absolute contrast and minimum text/paper areas unchanged.
    private static boolean matches(int pixel,int expected) {
        for(int shift=0;shift<24;shift+=8)
            if(Math.abs(((pixel>>shift)&255)-((expected>>shift)&255))>1) return false;
        return true;
    }

    public static void main(String[] args) throws Exception {
        if(args.length!=1) throw new IllegalArgumentException("Expected book evidence directory");
        int failed=0;
        for(var name:new String[]{"bill","rotated","staff","blocked"}) {
            var image=ImageIO.read(Path.of(args[0],"scene-frontier-home18-book-"+name+".png").toFile());
            if(image.getWidth()!=1280 || image.getHeight()!=720)
                throw new IllegalArgumentException("Recalibrate for this stand resolution");
            int ink=0,paper=0;
            // 3x GUI, right column of the estimate or the hiring paragraph, above the controls.
            for(int y=205;y<366;y++) for(int x=name.equals("staff")?211:650;x<1040;x++) {
                int rgb=image.getRGB(x,y)&0xffffff;
                if(matches(rgb,0x312e26)) ink++;
                if(matches(rgb,0xeadbb5)) paper++;
            }
            System.out.println(name+" ink="+ink+" paper="+paper);
            if(ink<100 || paper<4000) failed++;
        }
        if(failed!=0) throw new AssertionError("Check text or background on "+failed+" pages");
    }
}
