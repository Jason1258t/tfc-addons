// Inputs are whole mB. The two products stay separate until regeneration finishes.
export const supply = (spent, chlorine) => Math.min(Math.floor(spent / 250), Math.floor(chlorine / 3));
export const space = (eastFree, southFree) => Math.min(Math.floor(eastFree / 200), Math.floor(southFree / 50));
export const reuse = (returned, water) => Math.min(Math.floor(returned / 200), Math.floor(water / 50));
export const ticks = (boards, mixer) => boards * (300 + (mixer ? 200 : 400));

export function installReturnCalculator(form) {
    const field = name => form.elements.namedItem(name);
    const value = name => Number(field(name).value);
    const output = form.querySelector('output');
    const update = () => {
        if (!form.checkValidity()) {
            output.textContent = 'Для каждого бака укажите целое число от 0 до 8000 мБ.';
            return;
        }
        const available = supply(value('spent'), value('chlorine'));
        const room = space(8000 - value('east'), 8000 - value('south'));
        const n = Math.min(available, room);
        const boards = reuse(200 * n, value('water'));
        const time = ticks(boards, value('mixer')) + (n - boards) * 300;
        const limits = [];
        if (value('spent') < (n + 1) * 250) limits.push('отработка');
        if (value('chlorine') < (n + 1) * 3) limits.push('хлор');
        if (value('east') + (n + 1) * 200 > 8000) limits.push('восточный выход');
        if (value('south') + (n + 1) * 50 > 8000) limits.push('южный выход');
        output.textContent = [
            'Полных партий регенерации — ' + n + '. Следующую ограничивают ' + limits.join(', ') + '.',
            'Расход — ' + 250*n + ' мБ отработки и ' + 3*n + ' мБ хлора. На востоке прибавится ' +
                200*n + ' мБ возврата, на юге ' + 50*n + ' мБ медного раствора.',
            'Плат из нового возврата — ' + boards + '. Долив воды — ' + 50*boards +
                ' мБ. Останется ' + 200*(n-boards) + ' мБ нового возврата.',
            'Сначала регенерация, затем травление — ' + time + ' тиков (' + time/20 + ' с при 20 TPS).'
        ].join('\n');
    };
    form.addEventListener('input', update);
    form.addEventListener('change', update);
    form.addEventListener('submit', event => event.preventDefault());
    form.querySelector('button').addEventListener('click', () => { form.reset(); update(); });
    update();
}
