import subprocess as sp, time, re, xml.etree.ElementTree as ET
def adb(*args):
 return sp.check_output(['adb','shell',*map(str,args)],text=True)
def find(word,tap=True):
 for attempt in range(9):
  time.sleep(2)
  try:
   adb('uiautomator','dump','/sdcard/view.xml')
   nodes=ET.fromstring(adb('cat','/sdcard/view.xml')).iter()
   nodes=list(nodes)
   if any("Pixel Launcher isn't responding" in n.get('text','') for n in nodes):
    for n in nodes:
     if n.get('text')=='Wait':
      x,y,u,v=map(int,re.findall(r'\d+',n.get('bounds')))
      adb('input','tap',(x+u)//2,(y+v)//2)
      break
    continue
   labels=[]
   for n in nodes:
    label=n.get('text','')+n.get('content-desc','')
    if label: labels.append(label)
    if word in label:
     print('Found',label,flush=True)
     x,y,u,v=map(int,re.findall(r'\d+',n.get('bounds')))
     if tap: adb('input','tap',(x+u)//2,(y+v)//2)
     return
   print(labels[:30],flush=True)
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
find('Song 1, Beat',False)
adb('am','force-stop','com.byso.musicproducer')
adb('am','start','-W','-n','com.byso.musicproducer/.ui.MainActivity')
find('Song 1, Beat',False)


find('Like')
find('Moments')
find('Open')
find('Shape your moment',False)
find('Close')
find('Video beat')
find('Keep original audio',False)
find('Close')

find('Remove track 1 from mix')
find('Start your mix',False)
find('Undo')
find('Song 1, Beat',False)
find('Remove track 1 from mix')
find('Start your mix',False)
find('Library')
find('Beat · 98 BPM',False)
