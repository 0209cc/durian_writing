"""Repaint original launcher and interface artwork. Requires Pillow and numpy."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter
import numpy as np
import random, math

out = Path(__file__).resolve().parents[1] / 'app/src/main/res/drawable-nodpi'
out.mkdir(exist_ok=True)
r = random.Random(471)
rng = np.random.default_rng(425)
noise = rng.normal
u = r.uniform

def wash(w,h,dx,dy):
    im = Image.fromarray(noise(0,1,(dy,dx)).astype('float32'))
    return np.asarray(im.resize((w,h),Image.Resampling.BICUBIC))

def feather():
    # Each vane is laid in separately so the paper threads show through near its edge.
    S = 14
    w = 108*S
    im = Image.new('RGBA',(w,w))
    d = ImageDraw.Draw(im)
    def dots(x,y,a,col): d.ellipse(((x-a)*S,(y-a)*S,(x+a)*S,(y+a)*S),fill=col)
    def ink(k): return (k,k+4,k+4,255)
    def line(ps,col,width=.1): d.line([(round(x*S),round(y*S)) for x,y in ps],col,max(1,int(S*width)),joint='curve')
    # Wet crescent underneath the nib, a calligraphic flick to the right.
    for j in range(460):
        k = u(-1,1)
        t = np.linspace(max(0,u(-.045,.03)+abs(k)*.035),u(.79,1.04)-max(0,k)*.08,76)
        x = 32 - 15*t + 68*t**2 - k*2.8*(1-t)**4
        y = 66.3 + 12*(1-(1-t)**4)-8.6*t**2 + k*(3-t*2.6)+noise(0,.068,len(t))
        line(zip(x,y),ink(int(u(12,41) + 27*abs(k)**6 + 55*(j%16==0))),u(.07,.22))
    for j in range(48):
        k = u(-1,1); t = np.linspace(u(.07,.29),u(.7,1),52)
        line(zip(31+52*t,76-6*t+1.45*np.sin(6*t)+2.4*k*np.minimum(1,4*t)+noise(0,.12,len(t))),ink(int(u(30,136))),.09)
    for j in range(73):
        x,y = r.choice([(31,68),(72,76),(32,72),(40,65)])
        dots(x+r.gauss(0,3.5),y+r.gauss(0,2.8),u(.14,.68)**2,ink(int(u(14,110))))
    for x,y,a in [(30,63,1.5),(26,65,.62),(35,60,.53),(65,78,.77),(74,73,.45)]: dots(x,y,a,ink(25))
    def stem(t): return (43+12*t+13*t*t,73-51*t)
    for side in (-1,1):
        for f in np.linspace(.20,.999,880):
            f=float(f); g=(f-.20)/.8
            span = math.sin(math.pi*g)**.66*(12.8+side*1.0)*(1-.22*g)
            gap=1
            for cut,amp in ([(.32,.37),(.50,.47),(.67,.21),(.72,.16)] if side<0 else [(.26,.26),(.415,.48),(.57,.35),(.777,.18)]):
                if cut < f < cut+.025: gap=min(gap,1-amp*(1-(f-cut)/.025))
            span *= gap*u(.963,1.036)
            x,y=stem(f)
            q=np.linspace(0,1,36)
            lift=span*((1.46 if side<0 else .55)+u(-.04,.04))*min(1,(1-f)*3.6)
            # Swept barbs and dry breaks in the outer contour.
            xx=x+side*span*q + span*.19*q**2
            yy=y-lift*(.68*q+.32*q*q)
            k=int((34 if side<0 else 20) + 21*math.sin(f*41) + 13*g + u(0,21))
            line(zip(xx,yy),ink(k),u(.12,.38))
            if r.random()<.16: line(zip(xx[-13:],yy[-13:]),ink(int(u(64,134))),.08)
    for i in range(60):
        f=u(.14,.31); x,y=stem(f); s=r.choice([-1,1]); q=np.linspace(0,1,40)
        line(zip(x+s*q*u(2,8)+np.sin(6*q)*.6,y-u(3,13)*q**1.7),ink(int(u(21,95))),u(.07,.22))
    for f in np.linspace(0,.94,750):
        x,y=stem(f); a=min(1.3,.08+f*9,1.77*(1-f)**.7)
        dots(x,y,a,ink(20))
        if f>.17: dots(x-.23,y,min((f-.17)*4,.74,1.12*(.95-f)),(0,0,0,0))
    d.polygon([(int(x*S),int(y*S)) for x,y in [(43,73),(43,66),(46,62),(46.8,66)]],ink(18))
    dots(44.65,66.3,.56,(0,0,0,0)); line([(43,73),(44.65,66.3)],(0,0,0,0),.18)
    # Cinnabar seal.
    d.rounded_rectangle((68*S,53*S,75*S,62*S),radius=S,fill='#ac382a')
    for pts in [[(69.1,60.6),(69.1,54.2),(73.9,54.2),(73.9,60.6),(69.1,60.6)],[(71.5,54.2),(71.5,60.5)],[(69,56.3),(71,56.3)],[(72,58.2),(74,58.2)]]: line(pts,'#ffefda',.55)
    a=np.asarray(im).copy(); a[:,:,:3]=np.clip(a[:,:,:3]+(noise(0,9,(w,w))+wash(w,w,65,65)*9)[:,:,None],0,255)
    art=Image.fromarray(a).resize((760,760),Image.Resampling.LANCZOS)
    im=Image.new('RGBA',(864,864)); im.alpha_composite(art,(52,74))
    im.save(out/'quill.png')

def mountains():
    w,h=1600,680
    y,x=np.mgrid[:h,:w]/np.array([h,w])[:,None,None]
    grain=wash(w,h,620,240)
    a=np.zeros_like(y)
    for i in range(5):
        ridge=np.array([np.interp(np.arange(w)/w,[0,.11,.23,.38,.55,.64,.71,.82,.92,1],row) for row in [
            [.39,.27,.37,.48,.41,.28,.35,.14,.25,.1], [.23,.44,.38,.53,.5,.42,.35,.46,.19,.3],
            [.51,.43,.54,.59,.58,.55,.40,.29,.40,.22], [.42,.55,.62,.66,.65,.60,.56,.48,.39,.51],
            [.56,.64,.72,.75,.74,.72,.68,.61,.55,.43]]])[i]
        for scale in (12,30,88,160,370,1000):
            ridge+=np.interp(np.arange(w)/w,np.linspace(0,1,scale),noise(0,.22/scale**.72,scale))
        dy=y-ridge[None,:]+.002*grain
        texture=wash(w,h,105,13)*.08+wash(w,h,320,19)*.045+grain*.04+wash(w,h,28,10)*.16
        mist=np.clip(1-(dy+.035*wash(w,h,10,9))/.24,0,1)
        layer=np.clip((.33+i*.125+texture)*mist,0,1)
        a=np.where(dy>=0,layer,a)
    shade=Image.fromarray(np.uint8(a*255)); d=ImageDraw.Draw(shade)
    def pine(X,Y,H):
        d.line((X,Y,X-1,Y-H),190,max(1,H//43))
        for _ in range(H*2):
            t=u(.04,1); s=r.choice([-1,1]); length=(1-t)**.61*H*u(.02,.24)
            xx=X+s*length; yy=Y-t*H
            d.line((X,yy+length*.25,xx,yy),r.randint(90,200))
            d.ellipse((xx-2,yy-1,xx+2,yy+1),r.randint(125,237))
    for xx in range(w):
        if (xx>1230 or xx<160) and r.random()<.22: pine(xx,int(ridge[xx]*h)+12,r.randint(16,42)+int(49*(xx/w)**17))
    for j in range(70):
        xx=u(0,w); yy=u(.73,.92)*h; d.line((xx,yy,xx+u(16,124),yy),r.randint(12,63),r.randint(1,3))
    d.polygon([(526,502),(552,509),(621,508),(642,502),(622,515),(548,515)],210)
    d.line((604,481,636,522),218,3); d.ellipse((589,463,599,474),240); d.polygon([(582,509),(589,476),(598,474),(609,508)],225)
    d.line((593,480,610,489),240,5);d.polygon([(582,468),(594,460),(605,468)],250)
    alpha=np.asarray(shade)*np.clip((1-y)/.25,0,1)*np.clip(y/.17,0,1)
    im=Image.new('RGBA',(w,h),'black'); im.putalpha(Image.fromarray(np.uint8(alpha))); im.save(out/'mist.png')

def paper():
    w=h=480
    g=128+noise(0,32,(w,h))+wash(w,h,120,120)*17+wash(w,h,32,32)*11
    tile=Image.fromarray(np.uint8(np.clip(g,0,255))); d=ImageDraw.Draw(tile)
    for _ in range(2400):
        x,y=u(0,w),u(0,h); d.line((x,y,x+u(-10,10),y+u(-6,6)),r.randint(34,222))
    tile.save(out/'xuan.png')
    w,h=720,160
    y,x=np.mgrid[:h,:w]/np.array([h,w])[:,None,None]
    edge=wash(w,h,12,106)*.017 + wash(w,h,34,132)*.007
    body=1+wash(w,h,8,13)*.035+wash(w,h,16,128)*.044+noise(0,.035,(h,w))
    a=np.clip((np.minimum(x,1-x)+edge-.017)*53,0,1)*np.clip((np.minimum(y,1-y)-.038+wash(w,h,28,5)*.009)*70,0,1)
    a*=np.clip(body-.19*np.abs(y-.5)**2-.12*(x>.87),0,1)
    im=Image.new('RGBA',(w,h),'black'); im.putalpha(Image.fromarray(np.uint8(a*255))); im.save(out/'stroke.png')

if __name__=='__main__':
    feather(); mountains(); paper()

