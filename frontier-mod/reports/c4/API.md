# C4 · Договор кладовщика

Пакет `frontier`, серверный поток. Один новый Easy NPC, работодатель лично владелец действующего поста I с площадью. Муниципальная касса и вакансии не нужны. Сценарий по образцу FreeFarmTest, отдельный ровный загруженный участок. В примере координаты абсолютные, их можно сдвигать вместе.

```java
BlockPos core = new BlockPos(1606,201,1611); // Wave3Post.seed(level,owner,core)
BlockPos foot = new BlockPos(1612,200,1602); // изголовье foot.east()
BlockPos work = new BlockPos(1614,200,1611);
BlockPos cash = new BlockPos(1615,200,1606);
// owner = FakePlayerFactory.get(level,new GameProfile(ownerId,"KeeperBoss"));
// добавить в level.players(), mayBuild=true, поставить пол Y=199 и обе половины кровати
owner.setPos(Vec3.atBottomCenterOf(work.south(2)));
var c = SettlementService.context(owner,core,true);
SettlementService.registerHome(c,foot);
for (var pos : List.of(work,cash)) {
    owner.setPos(Vec3.atBottomCenterOf(pos.south(2)));
    owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
    PrivateEmployment.placeChest(c,pos); // воздух над камнем, не ставить через setBlock
}
UUID npc = PrivateEmployment.sign(c,foot,work,cash); // обе пусты, это согласие на ставку и списание
// только теперь положить обычные numismatics:spur в cash и груз в work слот 0
boolean ready = PrivateEmployment.canWork(level,npc,owner.getUUID());
PrivateEmployment.View v = PrivateEmployment.view(c,npc);
long paid = v.paid(), owed = v.owed(), balance = v.balance(); // spur
boolean closed = PrivateEmployment.dismiss(c,npc); // true после ухода и освобождения койки и работы
PrivateEmployment.View result = PrivateEmployment.repay(c,npc); // в том числе после ухода
```

Команды после `/frontier-settlement <core>` — `bed <bed>`, два раза `private-place <pos>`, затем `private-sign <bed> <work> <cash>`, `private-status <npc>`, `private-dismiss <npc>`, `private-repay <npc>`. Позиция — три числа. Для установки держать в основной руке обычный сундук, находиться не далее 4 блоков, оставить воздух сверху и место для NPC сбоку. Координаты в пределах 64 по X/Z и 32 по Y от ядра. Приёмник (1625,200,1611) маршрута не регистрируется в C4.

Успешная подпись сразу возвращает UUID живого кладовщика у рабочего сундука. `town.residence(npc)` даёт PRIVATE, warehouse_keeper, contract().employer() = UUID игрока, work() = work.asLong(). C4 не меняет груз. canWork требует подлинные точки и жителя, действующий договор без долга. Не требует близости к работе во время переноса.

Ставка 1 spur за полные 375 тиков дежурства (64 за 24 000), проверка каждые 15 gameTime, первый расчёт через 375…389 тиков при непрерывной доступности, второй через следующие 375. Не перематывать часы. Пример — после подписи положить 1 spur в cash, через 400 тиков ожидать paid=balance=1, owed=0, через 780 — paid=1, owed=1 и canWork=false. Долг останавливает новые начисления. Пополнить кассу и вызвать repay, повтор результата не меняет. Либо сначала dismiss, проверить свободные bed/work и сохранённый долг через view, затем repay из прежнего cash. Для продолжительного маршрута положить больше spur до первого расчёта. После рестарта заново создать контекст с тем же UUID владельца, не повторять placeChest/sign. Чужой игрок, даже оператор, не вправе подписывать, читать баланс, погашать и увольнять.

При dayTime=3000 таймер тот же, используется только gameTime. В начале второго запуска дождаться загрузки NPC, проверить `PrivateEmployment.view(c,npc)` со старым ID, прежние paid, owed и balance, `c.town().residence(npc)`, `SettlementPayroll.get(level).account(npc)==null` и фактический остаток в cash. После dismiss=true ожидается `c.town().residence(npc)==null && c.town().freeHome(foot.east().asLong())`. Долг остаётся в view до repay. После погашения view остаётся доступен, уволенный не выходит на работу. При замене кассы результат спорный, не подставлять новую на место старой для погашения.

**Стык L1.** Вставить запрет при грузе в `PrivateEmployment.dismiss(c,npc)` сразу после проверки работодателя, перед сменой статуса на RETIRING. Это единственный путь от действующего договора к уходу. Автоматический повтор завершает уже начатый уход. Вызов canWork во время ухода возвращает false.

Учитываются только окна WORK из routines.json, [1000,5500) и [6500,9500) по dayTime. При ходе 1:1 номинал 4500 и 3000 тиков — 12 и 8 spur. После перерыва более 15 тиков первая проверка только возобновляет отсчёт. Поэтому для двух целых окон после отдыха при шаге 15 без иных пропусков учитываются 4485 и 2985 тиков. С нулевого остатка к концу первого окна выплачено 11 spur и перенесено 360 тиков, к концу второго — суммарно 19 spur и перенесено 345 тиков. В дальнейшем выплата за день может достигать 20 spur с учётом остатка. 64 spur соответствуют 24 000 тиков непрерывного дежурства, это не дневной оклад частника. При остановленном dayTime=3000 окно остаётся открытым, расчёт идёт по gameTime. Не требуется настройка распорядка частника.
