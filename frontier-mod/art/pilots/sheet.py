"""Lay out actual render.mjs output. Pillow, macOS fonts or DejaVu Sans."""
from pathlib import Path
import sys
from PIL import Image, ImageDraw, ImageFont

out = Path(__file__).resolve().parent
tmp = Path(sys.argv[1])
assets = out.parents[1] / 'src/main/resources/assets/frontier'
ink, muted, teal, red = '#202f2d', '#63675f', '#166762', '#994d36'
paper, wash, line = '#f6f2e7', '#e4ece4', '#cecdbf'
N = Image.Resampling.NEAREST


def label(x, y, text, size=20, color=ink, bold=False, center=False):
    for family in (('/System/Library/Fonts/Supplemental/Arial Bold.ttf', 'DejaVuSans-Bold.ttf')
                   if bold else ('/System/Library/Fonts/Supplemental/Arial.ttf', 'DejaVuSans.ttf')):
        try:
            font = ImageFont.truetype(family, size)
            break
        except OSError:
            continue
    draw.text((x, y), text, color, font=font, anchor='mm' if center else 'lm')


def start(height, title, caption, number):
    global sheet, draw
    sheet = Image.new('RGB', (1680, height), paper)
    draw = ImageDraw.Draw(sheet)
    draw.rectangle((0, 0, 1680, 126), fill=ink)
    label(44, 43, title, 40, paper, True)
    label(46, 92, caption, 21, '#c7d7ca')
    label(1440, 45, 'FRONTIER    /    '+number, 21, '#e9c88b', True)


def pic(x, y, name, size=None, stage='pilot', crop=False):
    im = Image.open(tmp/stage/(name+'.png')).convert('RGBA')
    if crop:
        im = im.crop(im.getbbox())
    if size:
        im.thumbnail((size, size), N)
        if max(im.size)<size:
            im = im.resize(tuple(round(d*size/max(im.size)) for d in im.size), N)
    sheet.paste(im, (x-im.width//2, y-im.height//2), im)


def rule(y):
    draw.line((40, y, 1640, y), fill=line, width=2)


start(1480, 'Фактория и рынок', 'Слева — база c850bddc. Справа — пилоты из игровых JSON и PNG. Освещение и камера для каждой пары совпадают.', '01')
draw.rectangle((645, 127, 1070, 1149), wash)
for x, name in [(45,'ОБЪЕКТ'), (275,'БЫЛО   /   c850bddc'), (665,'ПИЛОТ'), (1104,'ИНВЕНТАРЬ'), (1396,'РЯДОМ В TFC')]:
    label(x, 163, name, 21, teal if x==665 else muted, True)
for x, text in [(344,'Фасад'),(540,'Изометрия'),(737,'Фасад'),(948,'Изометрия'),(1149,'Было'),(1284,'Стало')]:
    label(x,201,text,18,muted,False,True)
for i,(name,subtitle,key,note,ref,reference) in enumerate([
    ('Ядро','До сборки','factoria_core','Закрытая скоба','wood_barrel_oak','Дубовая бочка'),
    ('Ядро','В сборе','factoria_core_formed','Открытая ведомость','wood_workbench_oak','Дубовый верстак'),
    ('Лавка','Оба режима','market_stall','Открытый прилавок','rock_bricks_granite','Гранитная кладка'),
    ('Планировщик','Предмет','market_planner','Два угла площади','unrefined_paper','Бумага и стержень')]):
    y=338+i*232
    rule(y-116)
    label(43,y-61,'0'+str(i+1),18,red,True)
    label(43,y-24,name,26,ink,True)
    label(43,y+13,subtitle,21,teal,True)
    label(43,y+52,note,18,muted)
    for stage,x,z,s in [('base',344,540,1149),('pilot',737,948,1284)]:
        if i==3:
            pic(x,y,key+'-144',144,stage)
            pic(z,y,'planner-angle',206,stage)
        else:
            pic(x,y,key+'-front',144,stage,True)
            pic(z,y,key+'-north',215,stage)
        if i!=1:
            pic(s,y-25,key+'-144',110,stage)
            for dx,w in [(-24,16),(23,32)]:
                draw.rectangle((s+dx-20,y+38,s+dx+20,y+78),'#82847e')
                pic(s+dx,y+58,key+'-'+str(w),None,stage)
    if i==1:
        label(1216,y-14,'В слоте всегда',19,muted,False,True)
        label(1216,y+14,'закрытое ядро',19,muted,False,True)
    if i==3:
        pic(1452,y-14,ref,96)
        pic(1556,y-14,'metal_rod_wrought_iron',96)
    else:
        pic(1505,y-14,ref,190)
    label(1505,y+88,reference,19,muted,False,True)
rule(1150)
label(43,1192,'В окружении сборки',24,ink,True)
label(43,1232,'TFC 4.2.9  /  MC 1.21.1',19,muted)
for i,(k,t) in enumerate([('wood_planks_oak','Доски TFC'),('factoria_core_formed-north','Ядро'),('wood_workbench_oak','Верстак TFC'),('market_stall-north','Лавка'),('rock_bricks_granite','Гранит TFC'),('barrel','Бочка MC'),('cartography_table','Стол картографа MC')]):
    x=346+i*198
    pic(x,1260,k,184)
    label(x,1371,t,18,ink,False,True)
rule(1400)
label(43,1440,'Серые поля — 16 и 32 px при масштабе листа 100%. Наклонный вид планировщика — проекция спрайта толщиной в один пиксель. Рендеры вне клиента.',19,muted)
sheet.save(out/'comparison.png')

start(1550,'Повороты и сборка','Камера неподвижна. Поворачивается блок. Во второй паре строк меняется только служебный признак системной лавки.', '02')
for i,d in enumerate(['СЕВЕР   0°','ВОСТОК   90°','ЮГ   180°','ЗАПАД   270°']):
    label(472+i*322,170,d,20,teal,True,True)
for i,(name,v,key) in enumerate([('Ядро','formed=false','factoria_core'),('Ядро','formed=true','factoria_core_formed'),('Лавка','system=false','market_stall'),('Лавка','system=true','market_stall_system')]):
    y=305+210*i
    rule(y-105)
    label(48,y-15,name,26,ink,True)
    label(48,y+21,v,21,muted)
    for j,d in enumerate(['north','east','south','west']):
        pic(472+j*322,y,key+'-'+d,205)
rule(1040)
for i,(k,t) in enumerate([('assembled','Фасад  /  23 блока'),('axon','3 × 3 × 3  /  вид с угла'),('factoria_frame','Каркас'),('factoria_roof','Навес')]):
    x=244+i*392
    label(x,1082,t,22,ink,True,True)
    if i<2:
        pic(x,1280,k,330)
    else:
        for j,suffix in enumerate(['','_formed']):
            pic(x-88+j*176,1278,k+suffix+'-north',178)
            label(x-88+j*176,1400,['До сборки','В сборе'][j],18,muted,False,True)
label(44,1502,'В центре видна ведомость. С угла её закрывает опора. У каркаса и навеса общие состояния для всего блока, без отдельных моделей угла или кромки.',19,muted)
sheet.save(out/'states.png')

start(1660, 'Задел и интерфейс', 'Модели без собственной регистрации, развёртки NPC и исходный фон экрана. Подписи обозначают имена файлов.', '03')
label(44, 168, 'Модели без регистрации', 26, ink, True)
future = ['job_board','payroll_chest','stock_ledger','warehouse_rack','construction_table','market_stall_supplier','market_stall_broker','room_key','courier_route','schematic_order','building_blueprint']
for i,key in enumerate(future):
    x,y=160+(i%6)*270,265+(i//6)*182
    pic(x,y,key+'-144')
    label(x,y+81,key,18,muted,False,True)
rule(565)
label(44,610,'Скины 64 × 64',26,ink,True)
label(268,610,'Бирюзовым выделены четыре локальных PNG, указанные в пресетах Easy NPC.',20,muted)
for i,path in enumerate(sorted((assets/'textures/entity').glob('*.png'))):
    x,y=160+i%6*270,721+i//6*201
    im=Image.open(path).convert('RGBA').resize((128,128), N)
    draw.rectangle((x-64,y-64,x+63,y+63), '#ded9cc')
    sheet.paste(im,(x-64,y-64),im)
    snbt=assets.parents[1]/'data/frontier/easy_npc/preset'/(path.stem+'.npc.snbt')
    preset=snbt.exists() and ('frontier:textures/entity/'+path.name) in snbt.read_text()
    label(x,y+88,path.stem,17,teal if preset else muted,preset,True)
rule(1250)
im=Image.open(tmp/'frontier-mod/src/main/resources/assets/frontier/textures/gui/factoria_core.png').resize((352,380),N)
sheet.paste(im,(44,1265))
label(454,1325,'Исходный фон c850bddc  /  176 × 190',27,ink,True)
for i,text in enumerate(['На фоне нарисованы ячейки, хотя окно содержит шесть строк данных и две кнопки.',
                         'Сетка проходит под текстом. Для строк нужна однотонная середина с полями по 10 px.',
                         '«Уровень торговли: 3 (пороги 0/50/200)» занимает примерно 204 px при доступных 156 px.',
                         'См. лист 04. Новый фон и короткая подпись приняты во второй партии.']):
    label(455,1389+i*45,text,21,muted)
sheet.save(out/'audit.png')

start(1750,'Фактория в сборе', 'Каркас, единый навес и экран управления. Одинаковая камера для трёх фасадов, все 23 части в собранной модели.', '04')
for i,(k,t,stage) in enumerate([('assembled','База c850bddc','base'),('broken','Новая  /  без центра крыши','pilot'),('assembled','Новая  /  в сборе','pilot'),('axon','Вид с угла','pilot')]):
    x=231+406*i
    label(x,179,t,23,teal if i==2 else ink,True,True)
    pic(x,400,k,384,stage)
rule(619)
for i,(k,t) in enumerate([('floor','Разрез по навесу'),('canvas','Полотно сверху'),('underside','Рейки снизу')]):
    x=202+340*i
    pic(x,801,k,305)
    label(x,978,t,21,ink,True,True)
for i,k in enumerate(['factoria_frame','factoria_roof']):
    y=711+184*i
    for j,key in enumerate([k+'-north',k+'_formed-north',k+'-144']):
        x=1160+j*190
        pic(x,y,key,156 if j<2 else 120)
        if i:
            label(x,978,['До сборки','В сборе','Инвентарь'][j],20,ink,False,True)
rule(1020)
label(44,1068,'Экран управления',29,ink,True)
label(375,1069,'Офлайн-макет по координатам FactoriaCoreScreen  /  шрифт MC 1.21.1  /  кнопки условные',21,muted)
for i,(k,t) in enumerate([('old','Было  /  строка за рамкой'),('new','С площадью'),('empty','После сброса'),('english','Проверка английского')]):
    x=[264,696,1084,1472][i]
    pic(x,1304,'gui-'+k,444 if not i else 380)
    label(x,1535,t,21,teal if i else red,True,True)
rule(1582)
label(44,1631,'Уровень торговли  /  ширина строки уменьшена с 204 до 149 px при поле 156 px. Пороги остались прежними.',23,ink,True)
label(44,1686,'В макете используются примерные данные. Значения и доступность кнопок определяет игра. Подложка и локализация взяты из ресурсов мода.',20,muted)
sheet.save(out/'factoria.png')

start(1610,'Люди фактории', 'Четыре действующих пресета Easy NPC 7.20.0  /  оригинальные развёртки 64 × 64  /  одна палитра с факторией и рынком', '05')
for x,name in [(455,'Старый PNG'),(663,'Новый PNG'),(872,'Спереди'),(1086,'В три четверти'),(1301,'Сбоку'),(1514,'Сзади')]:
    label(x,179,name,21,muted,True,True)
for i,(role,title,sign) in enumerate([
    ('trader_supplier','Снабженец','Перевязь и тюк'),
    ('trader_broker','Скупщик','Винный кафтан и кошель'),
    ('guest_traveler','Путешественник','Охристый капюшон'),
    ('guest_job_seeker','Соискатель','Заплаты на рукавах')]):
    y=371+i*326
    rule(y-162)
    label(44,y-47,title,28,ink,True)
    label(44,y-4,role,22,teal)
    label(44,y+41,sign,20,muted)
    for x,root in [(455,tmp/'frontier-mod'),(663,out.parents[1])]:
        tile=Image.open(root/f'src/main/resources/assets/frontier/textures/entity/{role}.png').convert('RGBA').resize((192,192),N)
        draw.rectangle((x-96,y-96,x+95,y+95),'#ded9cc')
        sheet.paste(tile,(x-96,y-96),tile)
    for x,view in [(872,'front'),(1086,'angle'),(1301,'side'),(1514,'back')]:
        pic(x,y,role+'-'+view,284,'npc',True)
rule(1512)
label(44,1557,'Проекции по UV VillagerModel. В исходных пресетах не было ссылки на скин. Новые пути проверены при чтении и записи NBT вне клиента.',20,muted)
sheet.save(out/'visitors.png')

start(1790,'Резерв профессий и гостей','У этих 14 вариантов нет пресетов. Показаны художественные заготовки, без изменения состава жителей и игровых ролей.', '06')
groups=[
    ('worker_animal_keeper','Животновод'), ('worker_artisan','Ремесленник'),
    ('worker_distiller','Винокур'), ('worker_stockkeeper','Кладовщик'),
    ('worker_cheesemaker','Сыровар'), ('worker_farmer','Фермер'),
    ('worker_courier','Курьер'), ('worker_builder','Строитель'),
    ('trader_contractor','Подрядчик'), ('trader_schematic','Торговец схемами'),
    ('trader_supplier_caravan','Снабженец каравана'), ('trader_broker_caravan','Скупщик каравана'),
    ('guest_wanderer','Странник'), ('guest_pilgrim','Паломник')]
for i,(role,title) in enumerate(groups):
    x=233+i%4*404
    y=303+i//4*402
    if i and i%4==0:
        rule(y-166)
    pic(x-84,y,role+'-angle',270,'npc',True)
    pic(x+79,y,role+'-back',244,'npc',True)
    label(x,y+163,title,23,ink,True,True)
    label(x,y+195,role,18,muted,False,True)
label(865,1463,'Общая основа',27,teal,True)
label(865,1514,'Четыре исходных лица, разные головные уборы,',22,ink)
label(865,1550,'фартуки и поясные принадлежности. На каждой',22,ink)
label(865,1586,'развёртке проверены также фасад и профиль.',22,ink)
sheet.save(out/'wardrobe.png')
