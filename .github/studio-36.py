import base64, subprocess as sp, time, re, sys, xml.etree.ElementTree as ET
def adb(*a): return sp.check_output(['adb','shell',*map(str,a)],text=True)
def find(word,tap=True):
 for _ in range(12):
  time.sleep(2)
  try:
   adb('uiautomator','dump','/sdcard/view.xml'); nodes=list(ET.fromstring(adb('cat','/sdcard/view.xml')).iter())
   wait=any("isn't responding" in n.get('text','') for n in nodes)
   for n in nodes:
    label=n.get('text','')+n.get('content-desc','')
    if (label=='Wait' if wait else word in label):
     x,y,u,v=map(int,re.findall(r'\d+',n.get('bounds')))
     if tap or wait: adb('input','tap',(x+u)//2,(y+v)//2)
     if not wait: print('Found',label,flush=True); return
     break
  except Exception as e: print(e)
 print([n.get('text','')+n.get('content-desc','') for n in nodes][:60]); raise Exception('Missing '+word)
def shot(n):
 time.sleep(4); import base64
 print('SHOT '+n+'.png '+base64.b64encode(sp.check_output(['adb','exec-out','screencap','-p'])).decode(),flush=True)
def start():
 adb('am','force-stop','com.byso.musicproducer'); adb('am','start','-W','-n','com.byso.musicproducer/.ui.MainActivity')
start()
if sys.argv[1]=='old':
 find('Make beat'); find('Tune Studio',False); shot('oldbeat'); find('Tune Studio'); find('Add tune to timeline'); find('Song 1, Beat',False)
else:
 assert 'versionCode=36' in adb('dumpsys','package','com.byso.musicproducer')
 find('Song 1, Beat',False); find('Song 1, Beat'); find('Drums part',False)
 find('Menu'); find('Beat maker, all'); find('Tune Studio',False); shot('newbeat'); find('My beats'); find('Sync beats',False); shot('newbeat2'); find('Back to my mix')
 start(); find('Song 1, Beat',False)
