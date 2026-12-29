import * as T from 'three';
import {OrbitControls} from 'three/addons/controls/OrbitControls.js';
import {OBJLoader} from 'three/addons/loaders/OBJLoader.js';
import data from './models.json';

const $ = s=>document.querySelector(s);
const el=$('main'), scene=new T.Scene(), cam=new T.OrthographicCamera(-2,2,2,-2,.05,60);
const r=new T.WebGLRenderer({antialias:true,alpha:true});
r.setPixelRatio(Math.min(2,window.devicePixelRatio || 1));
el.append(r.domElement);
const redraw=()=>r.render(scene,cam);
const controls=new OrbitControls(cam,r.domElement);
controls.enablePan=false; controls.minZoom=.65; controls.maxZoom=5;
controls.addEventListener('change',redraw);
scene.add(new T.HemisphereLight(0xfffcf5,0xe7eeff,1.8));
for(const [x,y,z,p] of [[-4,7,5,2.1],[4,4,-5,1.45]]){
    const l=new T.DirectionalLight(0xfffcf5,p); l.position.set(x,y,z);scene.add(l);
}
const mat = src=>{
    const tex=new T.TextureLoader().load(src,redraw);
    tex.colorSpace=T.SRGBColorSpace;
    tex.magFilter=T.NearestFilter;tex.minFilter=T.NearestFilter;
    return new T.MeshStandardMaterial({map:tex,metalness:.08,roughness:.72,alphaTest:.02,transparent:true});
};
// Corners in local X,Y,Z. Front, up, right span each outward-facing quad.
const faces={east:[0,1,2,-1,1,1],west:[0,-1,2,1,1,1],south:[2,1,0,1,1,1],
    north:[2,-1,0,-1,1,1],up:[1,1,0,1,2,-1],down:[1,-1,0,1,2,1]};
function boxes(m){
    const out=new T.Group();
    const materials=Object.fromEntries(Object.entries(m.textures).map(([k,tex])=>[k,mat(tex)]));
    for (const elem of m.elements){
        const {from:f,to:t,rotation:rot}=elem;
        for (const [name,face] of Object.entries(elem.faces)){
            const [axis,d,u,du,v,dv]=faces[name], verts=[], uv=[];
            const rect=face.uv||[du>0?f[u]:16-t[u],dv>0?16-t[v]:f[v],du>0?t[u]:16-f[u],dv>0?16-f[v]:t[v]];
            for(const [a,b] of [[-1,-1],[1,-1],[1,1],[-1,1]]){
                const point=[];
                point[axis]=(d>0?t:f)[axis]; point[u]=(a*du>0?t:f)[u];point[v]=(b*dv>0?t:f)[v];
                const vec=new T.Vector3(...point);
                if(rot){
                    const base=new T.Vector3(...rot.origin);
                    vec.sub(base).applyAxisAngle(new T.Vector3().setComponent('xyz'.indexOf(rot.axis),1),rot.angle*Math.PI/180).add(base);
                }
                verts.push(...vec.divideScalar(16).toArray());uv.push(rect[a>0?2:0]/16,1-rect[b>0?1:3]/16);
            }
            const g=new T.BufferGeometry();
            g.setAttribute('position',new T.Float32BufferAttribute(verts,3));
            g.setAttribute('uv',new T.Float32BufferAttribute(uv,2));
            g.setIndex([0,1,2,0,2,3]);g.computeVertexNormals();
            out.add(new T.Mesh(g,materials[face.texture.slice(1)]));
        }
    }
    out.rotation.y=Math.PI;
    return out;
}
const entries=[
['reactor','Химический чан','240 В · 4 А','Водный процесс идёт без нагревателя. Для аммиачной смеси проверена пара из нагревателя и компрессора.'],
['uv_reactor','УФ-реактор','240 В · 4 А','Для синтеза хлороводорода установите охладитель. Подайте водород слева и хлор справа.'],
['membrane_electrolyzer','Электролизёр','300 В · 8 А','Мембрана и 1000 мБ солёной воды дают 250 мБ водорода, 250 мБ хлора и 500 мБ щёлочи.'],
['air_collector','Сборщик воздуха','120 В · 2 А','Оставьте решётку свободной. Каждые 100 тиков справа выходит 781 мБ азота, слева 219 мБ кислорода.'],
['fluid_interface_display','Анализатор','120 В · 1 А','Подавайте от 25 мБ справа. Прервите подачу на 10 тиков. Слева заберите жидкость с сохранённым составом.'],
['etching_bath','Травильная ванна','До четырёх заготовок','Установите заготовку и трафарет. Для L1 требуется 250 мБ раствора. Откачивайте отработку снизу.'],
['metallurgical_processor','Процессор M13','240 или 600 В','Для возврата одной порции L1 нужны 250 мБ отработки с запада и 3 мБ хлора с севера. Выходы на востоке и юге.'],
['refrigerator','Холодильник','120 В · 1 А','Девять ячеек для еды TFC. Зелёная лампа показывает, что продукты охлаждаются.'],
['centrifuge','Центрифуга','240 В · 4 А · 125 тиков','Подайте смесь сверху. Плотная фракция выходит сбоку, лёгкая снизу. Для молока и эмульсий смотрите порядок в JEI.'],
['column','Ректификационная колонна','3 × 6 × 3 · нагрев снизу','Ввод спереди. Снизу выходят высококипящие вещества, выше — летучие. При перегонке нефти откачивайте газ с верхнего яруса.'],
['heater','Нагреватель','Левое гнездо · 650 К','Медные пояса и светлые изоляторы. Подходит только обычному чану.'],
['cooler','Охладитель','Левое гнездо · 293 или 278 К','Ребристый радиатор с вентилятором. В режиме термостата охлаждает смесь до 278 К.'],
['vacuum','Вакуумный насос','Правое гнездо · 200 %','Зелёный электродвигатель с высокой ловушкой. Удваивает рабочий объём закрытой газовой камеры.'],
['compressor','Компрессор','Правое гнездо · 50 %','Красный ресивер и два цилиндра. Уменьшает рабочий объём закрытой газовой камеры вдвое.']
];
const bodies={}, kit=$('#kit'), left=$('#left'), right=$('#right');
const picks=[['heater','compressor'],['cooler','vacuum']];
let selected=0, size=1;
function get(id){
    if(!bodies[id]){
        const m=data[id];
        if(m.mesh){
            const obj=new OBJLoader().parse(m.mesh), material=mat(m.texture);
            obj.traverse(o=>{if(o.isMesh)o.material=material;}); bodies[id]=obj;
        }else bodies[id]=boxes(m);
    }
    return bodies[id].clone();
}
function reset(){
    cam.position.set(-5,4.7,10);cam.zoom=1;cam.updateProjectionMatrix();controls.update();redraw();
}
function resize(){
    const w=el.clientWidth,h=el.clientHeight;
    if(!w||!h)return;
    const a=w/h,b=Math.max(size*.61,size*.71/a);
    r.setSize(w,h);Object.assign(cam,{top:b,bottom:-b,left:-b*a,right:b*a});
    cam.updateProjectionMatrix();redraw();
}
const group=new T.Group();
scene.add(group);
function rebuild(){
    const [id,title,state,text]=entries[selected];
    $('h1').textContent=title;$('#state').textContent=state;$('#desc').textContent=text;
    group.clear();group.position.set(0,0,0);
    group.add(get(id)); $('#meter').textContent='';
    if(selected<2){
        for(const [i,key] of picks[selected].entries()){
            if(!key) continue;
            const part=get(key);
            part.position.set((i?18:-18)/16,18/16,0);group.add(part);
        }
        const [t,p]=picks[selected];
        $('#meter').textContent=(t==='heater'?650:t==='cooler'?(selected===0?'293 / 278':293):298)+' К　·　'+(p==='vacuum'?200:p==='compressor'?50:100)+' % объёма';
        if(selected===1&&!t)$('#meter').textContent+='　·　нужен охладитель';
    }
    const box=new T.Box3().setFromObject(group);
    group.position.copy(box.getCenter(new T.Vector3()).negate());
    size=Math.max(...box.getSize(new T.Vector3()).toArray());
    resize();
}
const buttons=[];
function choose(n){
    selected=n;$('#phone').selectedIndex=n;
    buttons.forEach((b,i)=>b.setAttribute('aria-pressed',String(i===n)));
    kit.hidden=n>=2;
    if(n<2){
        for(const [index,s] of [left,right].entries()){
            s.replaceChildren(new Option('Пусто',''));
            for(const [key,name] of entries.slice(index?12:10,index?14:12)){
                if(n===1&&key==='heater')continue;
                s.add(new Option(name,key));
            }
            s.value=picks[n][index];s.onchange=()=>{picks[n][index]=s.value;rebuild();};
        }
    }
    rebuild(); reset();
}
entries.forEach(([key,name],i)=>{
    if([0,8,10].includes(i)){
        const h=document.createElement('small');h.textContent=({0:'АППАРАТЫ',8:'РАЗДЕЛЕНИЕ',10:'МОДУЛИ'})[i];$('aside').append(h);
    }
    const b=document.createElement('button');b.textContent=name;b.onclick=()=>choose(i);
    buttons.push(b);$('aside').append(b);$('#phone').add(new Option(name,i));
});
$('#phone').onchange=e=>choose(+e.target.value);
$('#reset').onclick=reset;
new ResizeObserver(resize).observe(el);
choose(0); $('img').hidden=true;

const sections=['чан','уф-реактор','электролизёр','воздух','анализатор','ванна','процессор','холодильник','центрифуга','колонна'];
$('#manual').onclick=()=>{
    $('dialog').showModal();
    document.getElementById(sections[selected]||'модули').scrollIntoView();
};
$('#close').onclick=()=>$('dialog').close();
$('#toc').onclick=()=>$('dialog').scrollTop=0;
$('#line').onclick=()=>$('#route').scrollIntoView();
