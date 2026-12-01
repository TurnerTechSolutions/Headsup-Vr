# Regenerates the store images. Needs: pip install playwright pillow && playwright install chromium
# Change the colors (BG1, BG2, TEAL, CORAL) or text below, then run: python make_assets.py
import os
from playwright.sync_api import sync_playwright
from PIL import Image
OUT=os.path.dirname(os.path.abspath(__file__))  # PNGs are written next to this script
BG1,BG2,TEAL,CORAL,INK="#121838","#2a3591","#2ec4b6","#ff6b5a","#121838"

# The mark in a 108x108 box (same geometry as the Android adaptive icon).
VISOR="M34,40 H74 A6,6 0 0 1 80,46 V62 A8,8 0 0 1 72,70 H62 C60,70 59,65 54,65 C49,65 48,70 46,70 H36 A8,8 0 0 1 28,62 V46 A6,6 0 0 1 34,40 Z"
def mark(x,y,size,ring="#1c2462"):
    s=size/108
    return f'''<g transform="translate({x},{y}) scale({s})">
      <path d="{VISOR}" fill="#fff"/>
      <rect x="35" y="48" width="38" height="9" rx="4.5" fill="{TEAL}"/>
      <rect x="35" y="59.5" width="22" height="4" rx="2" fill="{TEAL}" opacity=".45"/>
      <circle cx="79" cy="40" r="8.5" fill="{CORAL}" stroke="{ring}" stroke-width="3.5"/>
    </g>'''

def bg(w,h):
    return f'''<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="{BG1}"/><stop offset="1" stop-color="{BG2}"/></linearGradient>
      <radialGradient id="glow" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="{TEAL}" stop-opacity=".22"/>
      <stop offset="1" stop-color="{TEAL}" stop-opacity="0"/></radialGradient></defs>
      <rect width="{w}" height="{h}" fill="url(#g)"/>'''

def card(x,y,w,color,op=1.0,lines=(0.62,0.4)):
    h=w*0.3
    return f'''<g opacity="{op}"><rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{h*0.22}" fill="#fff" fill-opacity=".09" stroke="#fff" stroke-opacity=".16"/>
      <circle cx="{x+h*0.5}" cy="{y+h*0.5}" r="{h*0.26}" fill="{color}"/>
      <rect x="{x+h}" y="{y+h*0.28}" width="{(w-h*1.25)*lines[0]}" height="{h*0.14}" rx="{h*0.07}" fill="#fff" fill-opacity=".75"/>
      <rect x="{x+h}" y="{y+h*0.56}" width="{(w-h*1.25)*lines[1]}" height="{h*0.12}" rx="{h*0.06}" fill="#fff" fill-opacity=".4"/></g>'''

FONT="font-family:'Inter Display','Inter',sans-serif"
def word(x,y,size,anchor="start"):
    return f'<text x="{x}" y="{y}" text-anchor="{anchor}" style="{FONT};font-weight:800;font-size:{size}px;letter-spacing:-.5px" fill="#fff">HeadsUp <tspan fill="{TEAL}">VR</tspan></text>'
def tag(x,y,size,text,anchor="start",op=.72):
    return f'<text x="{x}" y="{y}" text-anchor="{anchor}" style="{FONT};font-weight:500;font-size:{size}px" fill="#fff" fill-opacity="{op}">{text}</text>'

assets={}
# Google Play icon: full square, Play applies its own mask.
assets["play-icon-512.png"]=(512,512,bg(512,512)+'<circle cx="256" cy="256" r="230" fill="url(#glow)"/>'+mark(-40,-40,592))
# Google Play feature graphic: keep the middle clear of edge-cropping.
assets["play-feature-graphic-1024x500.png"]=(1024,500,bg(1024,500)+'<circle cx="250" cy="250" r="260" fill="url(#glow)"/>'
  +mark(70,60,380)+word(470,240,78)+tag(474,300,32,"Your phone's notifications, inside VR")
  +card(474,350,300,CORAL,.9)+card(790,350,190,TEAL,.55,(0.7,0.45)))
# SideQuest banner: key content in the central ~500x300.
W,H=2048,370
side=''.join(card(x,y,w,c,o) for x,y,w,c,o in [(90,70,330,CORAL,.55),(250,215,300,TEAL,.4),(1640,80,320,TEAL,.5),(1480,220,300,CORAL,.4)])
assets["sidequest-banner-2048x370.png"]=(W,H,bg(W,H)+f'<ellipse cx="{W/2}" cy="{H/2}" rx="420" ry="230" fill="url(#glow)"/>'+side
  +mark(W/2-250,H/2-112,170)+word(W/2-75,H/2+8,64)+tag(W/2-73,H/2+54,25,"Notifications in VR"))
# SideQuest icon tile (landscape).
assets["sidequest-icon-580x470.png"]=(580,470,bg(580,470)+'<circle cx="290" cy="190" r="200" fill="url(#glow)"/>'
  +mark(130,10,320)+word(290,395,64,"middle")+tag(290,438,24,"Notifications in VR","middle"))
# SideQuest feature banner.
W,H=2048,500
side=''.join(card(x,y,w,c,o) for x,y,w,c,o in [(1600,70,380,CORAL,.8),(1660,215,340,TEAL,.55),(1620,350,280,CORAL,.35)])
assets["sidequest-feature-banner-2048x500.png"]=(W,H,bg(W,H)+'<circle cx="360" cy="250" r="300" fill="url(#glow)"/>'+side
  +mark(140,30,440)+word(620,235,104)+tag(626,305,40,"See and reply to your phone's notifications in VR"))

with sync_playwright() as p:
    b=p.chromium.launch()
    for name,(w,h,body) in assets.items():
        pg=b.new_page(viewport={"width":w,"height":h})
        pg.set_content(f'<html><body style="margin:0"><svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}">{body}</svg></body></html>')
        pg.wait_for_timeout(200)
        path=f"{OUT}/{name}"; pg.screenshot(path=path,clip={"x":0,"y":0,"width":w,"height":h})
        im=Image.open(path)
        im=im.convert("RGBA") if name.startswith("play-icon") else im.convert("RGB")
        im.save(path,optimize=True)
        print(name, im.size, im.mode, os.path.getsize(path)//1024,"KB")
    b.close()
