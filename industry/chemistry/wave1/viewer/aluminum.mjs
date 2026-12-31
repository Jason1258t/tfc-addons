// One 100 mB ingot. A return tank cannot top up the separate fresh solution.
export const casting = stored => Math.ceil((100 - stored) / 5);
export const recovery = (n, seeded, washed) => 200*n + 25*(seeded + washed);
export const precipitation = (n, seeded) => 400*n - 200*seeded;
export const capacity = (metalFree, gasFree) => Math.min(Math.floor(metalFree/5), Math.floor(gasFree/50));

export function route(stored, seedMode, wash) {
    const n = casting(stored);
    const washed = wash ? n : 0;
    let fresh = 0, stock = 0, seeded = 0;
    const steps = [];
    for (let i = 0; i < n; i++) {
        const seed = seedMode === 'ready' || (seedMode === 'first' && i > 0);
        const recycled = stock >= 250;
        if (recycled) stock -= 250;
        else fresh += 250;
        if (seed) seeded++;
        stock += recovery(1, Number(seed), Number(wash));
        steps.push([i + 1, recycled ? 'Возврат' : 'Свежая', seed ? 'Да' : 'Нет', stock, fresh]);
    }
    const ticks = 1000*n + 200*washed + precipitation(n, seeded);
    return { n, washed, fresh, stock, seeded, ticks, steps };
}

export function installAluminumCalculator(form) {
    const field = name => form.elements.namedItem(name);
    const value = name => Number(field(name).value);
    const output = form.querySelector('output');
    const body = form.querySelector('tbody');
    const update = () => {
        body.replaceChildren();
        if (!form.checkValidity()) {
            output.textContent = 'Проверьте значения. В форме от 0 до 100 мБ, на выходах от 0 до 8000 мБ.';
            return;
        }
        const stored = value('stored');
        const seed = field('seed').value;
        const {n, fresh, stock, seeded, washed, ticks, steps} = route(stored, seed, field('wash').checked);
        if (!n) {
            output.textContent = 'В форме уже 100 мБ. Новые партии не нужны.';
            return;
        }
        const free = capacity(8000-value('metal'), 8000-value('gas'));
        const drain = Math.max(0, n-free);
        const lines = [
            'Партий до слитка — ' + n + '. Бокситовый порошок и коксовая пыль — по ' + n +
                '. Сверх 100 мБ останется ' + (stored+5*n-100) + ' мБ алюминия.',
            'Свежая щёлочь — ' + fresh + ' мБ. Возврат за весь цикл — ' + recovery(n, seeded, washed) +
                ' мБ, в конце в баке ' + stock + ' мБ. Вода на промывку — ' + 250*washed + ' мБ.',
            'Прокаливание даст ' + 50*n + ' мБ воды. Финальный этап даст ' + 5*n +
                ' мБ алюминия и ' + 50*n + ' мБ газа.',
            drain ? 'До остановки поместится партий — ' + free + '. Освободите дополнительно ' +
                Math.max(0, value('metal')+5*n-8000) + ' мБ под металл и ' +
                Math.max(0, value('gas')+50*n-8000) + ' мБ под газ.' : 'На обоих выходах хватит места.',
            'Последовательно без пауз — ' + ticks + ' тиков (' + ticks/20 + ' с при 20 TPS).'
        ];
        if (seed === 'first' && n > 1) lines.push('После последнего осаждения снимите затравку и прокалите её тоже.');
        output.textContent = lines.join('\n');
        for (const step of steps) {
            const row = body.insertRow();
            for (const v of step) row.insertCell().textContent = v;
        }
    };
    form.addEventListener('input', update);
    form.addEventListener('change', update);
    form.addEventListener('submit', event => event.preventDefault());
    form.querySelector('button').addEventListener('click', () => { form.reset(); update(); });
    update();
}
