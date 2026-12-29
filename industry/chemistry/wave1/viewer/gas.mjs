// Mirrors the in-game storage units in GasTankLogic at 293 K. No external data or game calls.
export const vessels = [
    ['S', 'Стальной', 10, 2],
    ['N', 'Нержавеющий', 20, 4],
    ['B', 'Из синей стали', 40, 6]
].map(([id, name, size, limit]) => ({
    id, name, size, limit, capacity: Math.floor(limit * 100000 * size / (8.3145 * 293))
}));

export function vessel(volume, concentration) {
    return vessels.find(v => v.capacity >= volume * Math.fround(concentration))?.id ?? 'X';
}

export function charge(offered, free, concentration) {
    return Math.min(25, offered, Math.floor(Math.max(0, free) / Math.fround(concentration)));
}

export function gate(supported, warm, clear, phase) {
    if (!supported || !warm || !clear) return 'X';
    return phase === 0 ? 'L' : phase === 1 ? 'G' : 'X';
}

export function batches(hydrogen, chlorine, catholyte) {
    return Math.max(0, Math.min(...[hydrogen, chlorine, catholyte].map((n, i) =>
        Math.floor((4000 - n) / (i === 2 ? 500 : 250)))));
}

export function outlets(...levels) {
    return batches(...levels) > 0 ? 'Y' : 'N';
}

export function installGasCalculator(form) {
    const field = name => form.elements.namedItem(name);
    const result = name => form.querySelector('[data-result="' + name + '"]');
    const valid = names => names.every(n => field(n).validity.valid);
    const value = n => Number(field(n).value);
    const gases = ['Водород', 'Хлор', 'Щёлочь'];
    const tanks = ['h2', 'cl2', 'alkali'];
    const tankPlan = () => {
        if (!valid(tanks)) {
            result('batches').textContent = 'Для каждого бака укажите целое число от 0 до 4000 мБ.';
            for (const id of tanks) result(id).value = 0;
            return;
        }
        const levels = tanks.map(value);
        const count = batches(...levels);
        const stops = [];
        levels.forEach((v, i) => {
            const dose = i === 2 ? 500 : 250;
            const deficit = v + dose * (count + 1) - 4000;
            if (deficit > 0) stops.push(gases[i] + ' −' + deficit + ' мБ');
            result(tanks[i]).value = v;
        });
        result('batches').textContent = 'Полных партий до остановки — ' + count +
            '. Чтобы провести ещё одну, отведите из выходов нужный объём. ' + stops.join(' · ') + '.';
    };
    const plan = () => {
        const panel = result('plan');
        const status = gate(value('type'), value('warm'), value('clear'), value('phase'));
        if (status === 'X') {
            panel.textContent = 'Приём закрыт. Проверьте вещество, фазу, температуру и незавершённую реакцию.';
            return;
        }
        if (!valid(['volume', 'concentration'])) {
            panel.textContent = 'Укажите объём целыми мБ и положительную концентрацию в пределах полей.';
            return;
        }
        const volume = value('volume'), c = value('concentration');
        const chosen = vessels.find(v => v.id === vessel(volume, c));
        const first = charge(volume, vessels.at(-1).capacity, c);
        if (!chosen) {
            panel.textContent = first > 0
                ? 'Одного баллона мало. В пустой баллон из синей стали войдёт до ' +
                    Math.floor(vessels.at(-1).capacity / Math.fround(c)) + ' мБ этой порции.'
                : 'При такой концентрации даже 1 мБ превышает предел переносного баллона.';
            return;
        }
        const operations = Math.ceil(volume / 25);
        panel.textContent = chosen.name + ' · ' + chosen.size + ' л · ' + chosen.limit + ' бар. Первая подача ' +
            charge(volume, chosen.capacity, c) + ' мБ. Минимум операций для всей порции — ' + operations +
            '. Последняя подача ' + ((volume - 1) % 25 + 1) + ' мБ.' +
            (status === 'L' ? ' Для старой порции принята комнатная температура при отсутствии данных.' : '');
    };
    const update = () => { tankPlan(); plan(); };
    form.addEventListener('input', update);
    form.addEventListener('change', update);
    form.querySelector('button').addEventListener('click', () => { form.reset(); update(); });
    form.addEventListener('submit', event => event.preventDefault());
    update();
}
