import subprocess as sp, time, re, xml.etree.ElementTree as ET
def adb(*args):
 return sp.check_output(['adb','shell',*map(str,args)],text=True)
def find(word,tap=True):
 for attempt in range(5):
  time.sleep(2)
  try:
   adb('uiautomator','dump','/sdcard/view.xml')
   nodes=ET.fromstring(adb('cat','/sdcard/view.xml')).iter()
   labels=[]
   for n in nodes:
    label=n.get('text','')+n.get('content-desc','')
    if label: labels.append(label)
    if word in label and (not tap or n.get('clickable')=='true'):
     print('Found',label,flush=True)
     x,y,u,v=map(int,re.findall(r'\d+',n.get('bounds')))
     if tap: adb('input','tap',(x+u)//2,(y+v)//2)
     return
   print(labels[:25])
  except Exception as e: print(e)
 raise Exception('Missing '+word)
find('Studio')
find('▶ Generate Tune')
find('four bars',False)
find('Yes')
find('Saved tunes (1)',False)
find('No · next')
find('1 yes · 1 no',False)
adb('am','force-stop','com.byso.musicproducer')
adb('am','start','-W','-n','com.byso.musicproducer/.ui.MainActivity')
find('Studio')
find('Saved tunes (1)',False)
