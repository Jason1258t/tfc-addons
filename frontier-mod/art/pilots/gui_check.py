"""Measure offline layouts using local MC 1.21.1 bitmap glyphs, without running a client."""
import io
import json
import sys
import zipfile
from pathlib import Path
from PIL import Image, ImageDraw

work=Path(sys.argv[1])
root=Path(__file__).resolve().parents[2]
mc=Path(sys.argv[2]) if len(sys.argv)>2 else Path.home()/'.gradle/caches/neoformruntime/artifacts/minecraft_1.21.1_client.jar'
glyphs={' ': (None,4)}
with zipfile.ZipFile(mc) as jar:
    for provider in json.loads(jar.read('assets/minecraft/font/include/default.json'))['providers']:
        if provider['type']!='bitmap':
            continue
        src='assets/minecraft/textures/'+provider['file'].split(':')[1]
        alpha=Image.open(io.BytesIO(jar.read(src))).convert('RGBA').getchannel('A')
        rows=provider['chars']
        w,h=alpha.width//len(rows[0]),alpha.height//len(rows)
        for y,row in enumerate(rows):
            for x,ch in enumerate(row):
                cell=alpha.crop((x*w,y*h,x*w+w,y*h+h))
                box=cell.getbbox()
                if box:
                    glyphs.setdefault(ch,(cell,round(box[2]*provider.get('height',8)/h)+1))

def width(text):
    return sum(glyphs[ch][1] for ch in text)

def draw_layout(base,language,clear):
    assets=base/'src/main/resources/assets/frontier'
    strings=json.loads((assets/f'lang/{language}.json').read_text())
    current=base==root
    bg=Image.open(assets/'textures/gui/factoria_core.png').convert('RGB')
    canvas=Image.new('RGB',(222,190),'#293332')
    canvas.paste(bg)
    d=ImageDraw.Draw(canvas)
    def place(label,y,color=None,center=False):
        color=color or ('#33291f' if current else '#404040')
        if current:
            assert width(label) <= 156, (label, width(label))
        x=88-width(label)//2 if center else 10
        for ch in label:
            glyph,advance=glyphs[ch]
            if glyph:
                canvas.paste(color,(x,y,x+glyph.width,y+glyph.height),glyph)
            x+=advance
    def tr(key,value=None):
        msg=strings['frontier.gui.'+key]
        return msg.replace('%s',str(value))
    place(strings['block.frontier.factoria_core'],8,'white',True)
    rows=[26+16*i for i in range(6)] if current else [24+12*i for i in range(6)]
    green='#215838' if current else '#2e7d32'
    assert rows[-1]+8 <= 116
    place(tr('state.formed'),rows[0],green)
    place(tr('owner','2d83ac47'),rows[1])
    place(tr('access.allowed'),rows[2],green)
    zone=tr('zone').replace('%1$s','24').replace('%2$s','24').replace('%3$s','-64')
    place(tr('zone.none') if clear else zone,rows[3])
    place(tr('completed_deals',221),rows[4])
    level=tr('trade_level',3)
    place(level,rows[5])
    if current:
        for msg in [tr('completed_deals',2**63-1),tr('core_missing'),tr('access.denied'),tr('owner.none'),tr('state.unformed'),zone]:
            assert width(msg)<=156, msg
    for y,key in [(128,'refresh'),(154,'clear_zone')]:
        disabled=clear and y==154
        d.rectangle((8,y,167,y+19),'#161719')
        d.rectangle((9,y+1,166,y+18),'#484848' if disabled else '#797979')
        d.line((9,y+1,166,y+1),'#656565' if disabled else '#ababab')
        place(tr('button.'+key),y+6,'#a0a0a0' if disabled else 'white',True)
    print(language,'current' if current else 'base','level',width(level),'max deals',width(tr('completed_deals',2**63-1)))
    return canvas.crop((0,0,176 if current else 222,190))

for name,base,lang,clear in [('old',work/'frontier-mod','ru_ru',False),('new',root,'ru_ru',False),('empty',root,'ru_ru',True),('english',root,'en_us',True)]:
    draw_layout(base,lang,clear).save(work/'pilot'/f'gui-{name}.png')
