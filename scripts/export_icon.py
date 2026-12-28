#!/usr/bin/env python3
"""Export launcher VectorDrawable paths to SVG for visual inspection; no device access."""
from pathlib import Path
import html
import json
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
RES=ROOT/'src/main/res'
ANDROID='{http://schemas.android.com/apk/res/android}'

def value(node,name,default=''):
    return node.get(ANDROID+name,default)

def vector_content(path,monochrome=False):
    def node_svg(node):
        if node.tag=='group':
            x,y=value(node,'pivotX','0'),value(node,'pivotY','0')
            tx,ty=value(node,'translateX','0'),value(node,'translateY','0')
            sx,sy=value(node,'scaleX','1'),value(node,'scaleY','1')
            rotation=value(node,'rotation','0')
            transform=f'translate({tx} {ty}) translate({x} {y}) rotate({rotation}) scale({sx} {sy}) translate({-float(x)} {-float(y)})'
            return '<g transform="'+transform+'">'+''.join(node_svg(child) for child in node)+'</g>'
        if node.tag!='path':raise ValueError('Unsupported vector node '+node.tag)
        attrs={'d':value(node,'pathData'),'fill':value(node,'fillColor','none')}
        if attrs['fill']=='#00000000':attrs['fill']='none'
        elif monochrome:attrs['fill']='#294F77'
        for source,target in [('strokeColor','stroke'),('strokeWidth','stroke-width'),('strokeLineCap','stroke-linecap'),('strokeLineJoin','stroke-linejoin')]:
            if value(node,source):attrs[target]=value(node,source)
        if value(node,'fillType')=='evenOdd':attrs['fill-rule']='evenodd'
        return '<path '+' '.join(k+'="'+html.escape(v,quote=True)+'"' for k,v in attrs.items())+'/>'
    return ''.join(node_svg(n) for n in ET.parse(path).getroot())

def svg(body,viewbox='0 0 108 108',size=1024):
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="{viewbox}">{body}</svg>\n'

def main():
    version=json.loads((ROOT/'project.json').read_text())['version_name']
    out=ROOT/'build/icon-preview';out.mkdir(parents=True,exist_ok=True)
    legacy=svg(vector_content(RES/'mipmap-anydpi-v21/ic_launcher.xml'))
    (ROOT/'dist/06Life-icon.svg').write_text(legacy)
    (out/'legacy.svg').write_text(legacy)
    bg=vector_content(RES/'drawable/ic_launcher_background.xml')
    fg=vector_content(RES/'drawable/ic_launcher_foreground.xml')
    for name,mask in [('circle','<circle cx="54" cy="54" r="36"/>'),('rounded','<rect x="18" y="18" width="72" height="72" rx="16"/>')]:
        body='<defs><clipPath id="mask">'+mask+'</clipPath></defs><g clip-path="url(#mask)">'+bg+fg+'</g>'
        (out/(name+'.svg')).write_text(svg(body,'18 18 72 72'))
    mono='<rect x="18" y="18" width="72" height="72" rx="36" fill="#D8E8FF"/>'+vector_content(RES/'drawable/ic_launcher_monochrome.xml',True)
    (out/'monochrome.svg').write_text(svg(mono,'18 18 72 72'))
    page='''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><title>06Life 图标</title><style>
    *{box-sizing:border-box}body{margin:0;background:#101820;color:#ecf2fa;font:16px "PingFang SC",sans-serif;padding:48px 64px}header{display:flex;align-items:center;justify-content:space-between}h1{margin:0;font-size:32px;font-weight:600}header span{color:#80b4ff;background:#243f5f;border-radius:8px;padding:8px 12px;font-size:14px}.body{display:flex;gap:80px;align-items:center;margin-top:28px}.hero{width:400px;height:400px}.right{flex:1}.eyebrow{color:#80b4ff;font-size:14px;letter-spacing:2px}h2{font-size:32px;font-weight:500;line-height:1.5;margin:12px 0 26px}.variants{display:flex;gap:30px}.variant{text-align:center;color:#a7b6c8;font-size:13px}.variant img{width:104px;height:104px;display:block;margin-bottom:16px}.sizes{margin-top:34px;display:flex;align-items:center;gap:24px}.sizes img{display:block}.sizes span{color:#a7b6c8;font-size:13px}.footer{margin-top:28px;padding-top:20px;border-top:1px solid #344355;color:#a7b6c8;font-size:13px}
    </style><header><h1>06Life</h1><span>__VERSION__ · 应用图标</span></header><div class="body"><img class="hero" src="legacy.svg"><div class="right"><div class="eyebrow">06 / LIFE</div><h2>深蓝底色<br>冰蓝与白色字标</h2><div class="variants"><div class="variant"><img src="rounded.svg">圆角适配</div><div class="variant"><img src="circle.svg">圆形适配</div><div class="variant"><img src="monochrome.svg">单色主题</div></div><div class="sizes"><img src="legacy.svg" width="64" height="64"><img src="legacy.svg" width="48" height="48"><img src="legacy.svg" width="32" height="32"><span>64 / 48 / 32 px</span></div></div></div><div class="footer">Android 5.1 车机常规图标 · 平板自适应图标 · 矢量绘制</div></html>'''
    (out/'index.html').write_text(page.replace('__VERSION__',version))
    print(out/'index.html')

if __name__=='__main__':main()
