"""Orthographic preview of the item OBJ including its metal housing and rotor."""
from pathlib import Path
import numpy as np
from PIL import Image
D=Path(__file__).resolve().parent
A=D/'pack/assets/destroy'
def load(name):
    mesh=(A/f'models/block/centrifuge/{name}.obj').read_text().splitlines()
    def vectors(key):
        return np.array([list(map(float,row.split()[1:])) for row in mesh if row.startswith(key+' ')])
    v,t,n=vectors('v'),vectors('vt'),vectors('vn')
    faces=np.array([[list(map(int,token.split('/'))) for token in row.split()[1:]] for row in mesh if row.startswith('f ')])-1
    tex=np.array(Image.open(A/f'textures/block/centrifuge/wave1.png').convert('RGB'))
    assert np.min(faces)>=0
    vertices=v[faces[:,:,0]]
    uv=t[faces[:,:,1]]
    normals=n[faces[:,0,2]]
    a,b,c,d=vertices.transpose(1,0,2)
    for j in range(4):
        e,f,g,h=np.roll(vertices,j,axis=1).transpose(1,0,2)
        assert np.min(np.sum(np.cross(f-e,g-e)*normals,axis=1))>0
    print(name,len(v),len(faces),np.min(vertices,axis=(0,1)),np.max(vertices,axis=(0,1)))
    return vertices,uv,normals,tex

def unit(v):
    return v/np.linalg.norm(v)

def view(data,eye,top=(0,1,0),width=920,height=730):
    vertices,uv,normals,tex=data
    eye=unit(eye)
    right=unit(np.cross(top,eye))
    up=unit(np.cross(eye,right))
    view=(vertices-[.5,.5,.5])@np.stack([right,-up,eye],axis=1)
    scale=min((width-60)/np.ptp(view[:,:,0]),(height-65)/np.ptp(view[:,:,1]))
    view[:,:,:2]-=(view[:,:,:2].max(axis=(0,1))+view[:,:,:2].min(axis=(0,1)))/2
    view[:,:,:2]=view[:,:,:2]*scale+[width/2,height/2]
    frame=np.zeros((height,width,4),dtype='uint8')
    zbuf=np.full((height,width),-np.inf)
    for v,t,n in zip(view,uv,normals):
        if eye@n<1e-6: continue
        lum=.58+.24*max(0,n@eye)+.4*max(0,n@unit(eye+up*2-right*1.1))
        for idx in [[0,1,2],[0,2,3]]:
            points=v[idx]
            (x,y,z),(u,vv,w),(p,q,r)=points
            u,vv,w=u-x,vv-y,w-z
            p,q,r=p-x,q-y,r-z
            denom=u*q-p*vv
            if abs(denom)<1e-8: continue
            x0,y0=np.floor(np.min(points[:,:2],axis=0)).astype(int)
            x1,y1=np.ceil(np.max(points[:,:2],axis=0)).astype(int)
            yy,xx=np.mgrid[y0:y1,x0:x1]
            dx,dy=xx+.5-x,yy+.5-y
            f=(dx*q-dy*p)/denom
            g=(dy*u-dx*vv)/denom
            zz=z+f*w+g*r
            mask=(f>=-1e-6)&(g>=-1e-6)&(f+g<=1.000001)&(zz>zbuf[y0:y1,x0:x1])
            if not np.any(mask):continue
            i,j=yy[mask],xx[mask]
            zbuf[i,j]=zz[mask]
            a,b,c=t[idx]
            tx,ty=((a+np.outer(f[mask],b-a)+np.outer(g[mask],c-a))*128).astype(int).T
            frame[i,j,:3]=(tex[127-ty,tx]*lum).clip(0,255)
            frame[i,j,3]=255
    return Image.fromarray(frame)


if __name__ == "__main__":
    v=view(load('item'),(-.68,.56,1),width=820,height=820)
    img=Image.new("RGB",v.size,"#e7e5df")
    img.paste(v,(0,0),v)
    img.save(D/"preview.png")
