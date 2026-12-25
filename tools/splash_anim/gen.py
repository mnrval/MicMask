# 从官方 micmask-icon-rounded.svg 的几何生成启动页绘制动画（AVD）与逐帧预览。
import io, os, sys
from svgpathtools import parse_path
HERE=os.path.dirname(os.path.abspath(__file__))
# ---- 几何（与 micmask-icon-rounded.svg 一致，单位 = 图标 108 坐标）----
OFF=36      # 图标在 180 视口中的偏移（与旧 splash_icon.png 一样占 60%）
BG='M24,0 L84,0 A24,24 0 0 1 108,24 L108,84 A24,24 0 0 1 84,108 L24,108 A24,24 0 0 1 0,84 L0,24 A24,24 0 0 1 24,0 Z'
MASK='M54,44 C50.5,44 48,46.4 43,47 C36,48 31,44 30,37 C34,31 44,31 49,35 C51,36.5 52.5,37 54,37 C55.5,37 57,36.5 59,35 C64,31 74,31 78,37 C77,44 72,48 65,47 C60,46.4 57.5,44 54,44 Z'
CAPS='M54,65 A12,12 0 0 1 42,53 L42,37 A12,12 0 0 1 66,37 L66,53 A12,12 0 0 1 54,65 Z'
STAND='M36,52 A18,18 0 0 0 72,52'
STEM='M54,70 L54,79'
BASE='M45,80 L63,80'
G1='M47,53 L61,53'; G2='M47,57.5 L61,57.5'
EYES='M37.5,39.6 A5,3 0 1 0 47.5,39.6 A5,3 0 1 0 37.5,39.6 Z M60.5,39.6 A5,3 0 1 0 70.5,39.6 A5,3 0 1 0 60.5,39.6 Z'
WL='M24,46 Q20,52 24,58'; WR='M84,46 Q88,52 84,58'
# ---- 插值 ----
def bez(x1,y1,x2,y2):
    def f(t):
        lo,hi=0.0,1.0
        for _ in range(50):
            m=(lo+hi)/2; x=3*(1-m)**2*m*x1+3*(1-m)*m*m*x2+m**3
            lo,hi=(m,hi) if x<t else (lo,m)
        m=(lo+hi)/2; return 3*(1-m)**2*m*y1+3*(1-m)*m*m*y2+m**3
    return f
def overshoot(t,T=2.0): t-=1; return t*t*((T+1)*t+T)+1
I={'fosi':(bez(.4,0,.2,1),'@android:interpolator/fast_out_slow_in'),
   'decel':(lambda t:1-(1-t)**2,'@android:interpolator/decelerate_quad'),
   'accel':(lambda t:t*t,'@android:interpolator/accelerate_quad'),
   'over':(overshoot,'@android:anim/overshoot_interpolator'),
   'lin':(lambda t:t,'@android:interpolator/linear')}
# ---- 时间轴（毫秒，总长 1000）----
A=[]; XML={}
def an(tg,prop,s,d,f,t,i='fosi'): A.append((tg,prop,s,d,f,t,i)); XML.setdefault((tg,prop),f)
an('bgg','scaleX',0,380,0.88,1,'decel'); an('bgg','scaleY',0,380,0.88,1,'decel')
an('bg','fillAlpha',0,160,0,1,'lin'); an('glow','fillAlpha',60,560,0,1,'fosi')
# 描线：面具、话筒头从顶部中线往两边勾；支架从底部往上长出两臂；立杆往下；底座从中间往两边
def sym(tg,s,d,i='fosi'): an(tg,'trimPathStart',s,d,0.5,0,i); an(tg,'trimPathEnd',s,d,0.5,1,i)
sym('o_caps',100,460); sym('o_mask',150,460)
sym('s_stand',230,420); an('s_stem','trimPathEnd',430,200,0,1,'fosi'); sym('s_base',540,260)
an('o_caps','strokeAlpha',700,180,1,0,'accel')
# 填色：话筒自下而上灌满，面具渐显
an('clip','top',480,320,66,24,'fosi')
an('maskf','fillAlpha',560,240,0,1,'fosi')
# 睁眼、格栅
an('eyesg','scaleY',650,260,0,1,'over')
an('g1','trimPathEnd',680,200,0,1,'fosi'); an('g2','trimPathEnd',730,200,0,1,'fosi')
# 声波：从中间往两端画出并外推，外圈涟漪继续扫出淡掉
for side,sg in (('L',-1),('R',1)):
    an('w'+side,'translateX',700,300,-sg*6,0,'decel'); sym('wp'+side,700,260,'decel')
    an('r'+side,'translateX',760,240,0,sg*8,'decel'); an('r'+side,'scaleY',760,240,1,1.25,'decel')
    an('rp'+side,'strokeAlpha',760,240,0.85,0,'accel')
XML[('rpL','strokeAlpha')]=0; XML[('rpR','strokeAlpha')]=0
def val(tg,prop,ms):
    rel=sorted([a for a in A if a[0]==tg and a[1]==prop],key=lambda a:a[2])
    v=XML[(tg,prop)]
    for _,_,s,d,f,t,i in rel:
        if ms<s: break
        v=t if ms>=s+d else f+(t-f)*I[i][0]((ms-s)/d)
    return v
def X(tg,prop,default=None):
    return XML.get((tg,prop),default)
def g(x): return ('%.4f'%x).rstrip('0').rstrip('.')
def clipd(top): return f'M40,66 L68,66 L68,{g(top)} L40,{g(top)} Z'
# 面具渐变 objectBoundingBox (0,0)-(1,1) 换成用户坐标
MB=parse_path(MASK).bbox()  # xmin,xmax,ymin,ymax
# 绘制层（按 SVG 顺序）
# ---------------- AVD ----------------
def avd():
    def path(name,d,**kw):
        a=''.join(f' android:{k}="{v}"' for k,v in kw.items())
        n=f' android:name="{name}"' if name else ''
        return f'<path{n} android:pathData="{d}"{a} />'
    W=dict(strokeColor='#FFFFFFFF',strokeLineCap='round')
    s=[]
    s.append(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- 启动页图标绘制动画（Android 12+ 的 Theme.MicMask.Starting 使用；更低版本用静态 splash_icon.png）。
     由官方标志 micmask-icon-rounded.svg 的几何生成（tools/splash_anim/gen.py），结束帧与标志一致。
     约 1 s：底板浮现 → 白线从话筒头、面具顶部中线向两侧勾出轮廓，支架、立杆、底座依次画出 → 话筒自下而上填色、面具显色
     → 面具睁眼、格栅划出 → 两侧声波画出并向外扫出涟漪。 -->
<animated-vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt">
    <aapt:attr name="android:drawable">
        <vector android:width="288dp" android:height="288dp" android:viewportWidth="180" android:viewportHeight="180">
        <group android:translateX="{OFF}" android:translateY="{OFF}">
            <group android:name="bgg" android:pivotX="54" android:pivotY="54" android:scaleX="{g(X('bgg','scaleX'))}" android:scaleY="{g(X('bgg','scaleY'))}">
                <path android:name="bg" android:pathData="{BG}" android:fillAlpha="0">
                    <aapt:attr name="android:fillColor">
                        <gradient android:type="linear" android:startX="0" android:startY="0" android:endX="108" android:endY="108">
                            <item android:offset="0" android:color="#FF1E1B3A" />
                            <item android:offset="0.6" android:color="#FF120F24" />
                            <item android:offset="1" android:color="#FF2A0E2A" />
                        </gradient>
                    </aapt:attr>
                </path>
                <path android:name="glow" android:pathData="{BG}" android:fillAlpha="0">
                    <aapt:attr name="android:fillColor">
                        <gradient android:type="radial" android:centerX="54" android:centerY="46" android:gradientRadius="40">
                            <item android:offset="0" android:color="#598B5CF6" />
                            <item android:offset="1" android:color="#008B5CF6" />
                        </gradient>
                    </aapt:attr>
                </path>
            </group>
            <group android:pivotX="54" android:pivotY="52.5" android:scaleX="0.68" android:scaleY="0.68" android:translateY="2">
                {path('s_stand',STAND,strokeWidth='4.2',trimPathStart='0.5',trimPathEnd='0.5',**W)}
                {path('s_stem',STEM,strokeWidth='4.2',trimPathEnd='0',**W)}
                {path('s_base',BASE,strokeWidth='4.2',trimPathStart='0.5',trimPathEnd='0.5',**W)}
                <group android:name="capsf">
                    <clip-path android:name="clip" android:pathData="{clipd(66)}" />
                    {path(None,CAPS,fillColor='#FFFFFFFF')}
                </group>
                {path('o_caps',CAPS,strokeWidth='1.6',trimPathStart='0.5',trimPathEnd='0.5',strokeLineJoin='round',**W)}
                {path('g1',G1,strokeColor='#FFC7D2FE',strokeWidth='1.6',strokeLineCap='round',trimPathEnd='0')}
                {path('g2',G2,strokeColor='#FFC7D2FE',strokeWidth='1.6',strokeLineCap='round',trimPathEnd='0')}
                <path android:name="maskf" android:pathData="{MASK}" android:fillAlpha="0">
                    <aapt:attr name="android:fillColor">
                        <gradient android:type="linear" android:startX="{g(MB[0])}" android:startY="{g(MB[2])}" android:endX="{g(MB[1])}" android:endY="{g(MB[3])}">
                            <item android:offset="0" android:color="#FF1E1B4B" />
                            <item android:offset="1" android:color="#FF3B0764" />
                        </gradient>
                    </aapt:attr>
                </path>
                {path('o_mask',MASK,strokeWidth='1.6',strokeLineJoin='round',trimPathStart='0.5',trimPathEnd='0.5',strokeColor='#FFFFFFFF')}
                <group android:name="eyesg" android:pivotY="39.6" android:scaleY="0">
                    {path(None,EYES,fillColor='#FFF9A8D4')}
                </group>''')
    for side,d,cx in (('L',WL,22),('R',WR,86)):
        s.append(f'''
                <group android:name="w{side}" android:translateX="{g(X('w'+side,'translateX'))}">
                    {path('wp'+side,d,strokeWidth='3',strokeAlpha='0.85',trimPathStart='0.5',trimPathEnd='0.5',**W)}
                </group>
                <group android:name="r{side}" android:pivotX="{cx}" android:pivotY="52">
                    {path('rp'+side,d,strokeWidth='3',strokeAlpha='0',**W)}
                </group>''')
    s.append('''
            </group>
        </group>
        </vector>
    </aapt:attr>
''')
    tg={}
    for a in A: tg.setdefault(a[0],[]).append(a)
    for name,an_ in tg.items():
        s.append(f'''    <target android:name="{name}">
        <aapt:attr name="android:animation">
            <set>
''')
        for _,prop,st,d,f,t,i in an_:
            if prop=='top':
                s.append(f'''                <objectAnimator android:propertyName="pathData" android:valueType="pathType" android:valueFrom="{clipd(f)}" android:valueTo="{clipd(t)}" android:startOffset="{st}" android:duration="{d}" android:interpolator="{I[i][1]}" />
''')
            else:
                s.append(f'''                <objectAnimator android:propertyName="{prop}" android:valueType="floatType" android:valueFrom="{g(f)}" android:valueTo="{g(t)}" android:startOffset="{st}" android:duration="{d}" android:interpolator="{I[i][1]}" />
''')
        s.append('''            </set>
        </aapt:attr>
    </target>
''')
    s.append('</animated-vector>\n')
    return ''.join(s)
# ---------------- SVG 预览 ----------------
LEN={k:parse_path(v).length() for k,v in dict(s_stand=STAND,s_stem=STEM,s_base=BASE,o_caps=CAPS,o_mask=MASK,g1=G1,g2=G2,wpL=WL,wpR=WR).items()}
def frame(ms,bgcol='#F7F7F7'):
    v=lambda tg,p,dflt: val(tg,p,ms) if (tg,p) in XML else dflt
    def stroke(name,d,col,w,alpha=1,join='round'):
        a0=v(name,'trimPathStart',0); a1=v(name,'trimPathEnd',1); al=v(name,'strokeAlpha',alpha)
        if a1-a0<1e-4 or al<=1e-3: return ''
        L=LEN[name]
        dash='' if (a0<=0 and a1>=1) else f' stroke-dasharray="{(a1-a0)*L:.3f} {L*3:.3f}" stroke-dashoffset="{-a0*L:.3f}"'
        return f'<path d="{d}" fill="none" stroke="{col}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="{join}" stroke-opacity="{al}"{dash}/>'
    sc=v('bgg','scaleX',1)
    o=[f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 180 180"><rect width="180" height="180" fill="{bgcol}"/>',
       f'''<defs><linearGradient id="g" gradientUnits="userSpaceOnUse" x1="0" y1="0" x2="108" y2="108"><stop offset="0" stop-color="#1E1B3A"/><stop offset="0.6" stop-color="#120F24"/><stop offset="1" stop-color="#2A0E2A"/></linearGradient>
<radialGradient id="h" gradientUnits="userSpaceOnUse" cx="54" cy="46" r="40"><stop offset="0" stop-color="#8B5CF6" stop-opacity="0.35"/><stop offset="1" stop-color="#8B5CF6" stop-opacity="0"/></radialGradient>
<linearGradient id="mk" gradientUnits="userSpaceOnUse" x1="{MB[0]}" y1="{MB[2]}" x2="{MB[1]}" y2="{MB[3]}"><stop offset="0" stop-color="#1E1B4B"/><stop offset="1" stop-color="#3B0764"/></linearGradient>
<clipPath id="cl"><path d="{clipd(v('clip','top',24))}"/></clipPath></defs>''',
       f'<g transform="translate({OFF} {OFF})"><g transform="translate(54 54) scale({sc}) translate(-54 -54)">',
       f'<path d="{BG}" fill="url(#g)" fill-opacity="{v("bg","fillAlpha",1)}"/><path d="{BG}" fill="url(#h)" fill-opacity="{v("glow","fillAlpha",1)}"/></g>',
       '<g transform="translate(54 54.5) scale(0.68) translate(-54 -52.5)">',
       stroke('s_stand',STAND,'#FFFFFF',4.2), stroke('s_stem',STEM,'#FFFFFF',4.2), stroke('s_base',BASE,'#FFFFFF',4.2),
       f'<path d="{CAPS}" fill="#FFFFFF" clip-path="url(#cl)"/>', stroke('o_caps',CAPS,'#FFFFFF',1.6),
       stroke('g1',G1,'#C7D2FE',1.6), stroke('g2',G2,'#C7D2FE',1.6),
       f'<path d="{MASK}" fill="url(#mk)" fill-opacity="{v("maskf","fillAlpha",1)}"/>', stroke('o_mask',MASK,'#FFFFFF',1.6),
       f'<g transform="translate(0 39.6) scale(1 {v("eyesg","scaleY",1)}) translate(0 -39.6)"><path d="{EYES}" fill="#F9A8D4"/></g>']
    for side,d,cx in (('L',WL,22),('R',WR,86)):
        o.append(f'<g transform="translate({v("w"+side,"translateX",0)} 0)">{stroke("wp"+side,d,"#FFFFFF",3,0.85)}</g>')
        rs=v('r'+side,'scaleY',1)
        LEN['rp'+side]=LEN['wp'+side]
        o.append(f'<g transform="translate({v("r"+side,"translateX",0)} 0) translate({cx} 52) scale({rs}) translate({-cx} -52)">{stroke("rp"+side,d,"#FFFFFF",3,0)}</g>')
    o.append('</g></g></svg>')
    return ''.join(o)
def png(ms,bg='#F7F7F7',size=360):
    import resvg_py
    from PIL import Image
    return Image.open(io.BytesIO(bytes(resvg_py.svg_to_bytes(svg_string=frame(ms,bg),width=size,height=size)))).convert('RGB')
if __name__=='__main__':
    out=sys.argv[1] if len(sys.argv)>1 else os.path.join(HERE,'../../app/src/main/res/drawable/splash_anim.xml')
    open(out,'w').write(avd()); print('wrote',out)
