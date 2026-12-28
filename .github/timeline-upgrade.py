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
    if word in label:
     print('Found',label,flush=True)
     x,y,u,v=map(int,re.findall(r'\d+',n.get('bounds')))
     if tap: adb('input','tap',(x+u)//2,(y+v)//2)
     return
   print(labels[:25])
  except Exception as e: print(e)
 raise Exception('Missing '+word)
find('Library',False)
find('My Taste',False)
find('Coach')
find('Producer coach',False)
find('Done')
find('Make beat')
find('My beats')
find('Sync beats',False)
find('Tune Studio')
find('Add tune to timeline')
find('Beat ·',False)
adb('am','force-stop','com.byso.musicproducer')
adb('am','start','-W','-n','com.byso.musicproducer/.ui.MainActivity')
find('Beat ·',False)
