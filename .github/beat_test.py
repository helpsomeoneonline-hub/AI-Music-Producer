from playwright.sync_api import sync_playwright
import json,base64,math,struct
pcm=struct.pack('<44100h',*[int(16000*math.sin(i*.06)*(1-i%5400/5400)**4) for i in range(44100)])
mock="""<script>
let stored='',wavData=''
window.Producer={read:()=>'',save:()=>{},guide:()=>'{}',profile:()=>'Test',clips:()=>JSON.stringify([ {id:'a',title:'One',label:'Drums',kind:'DRUMS',start:1},{id:'b',title:'Two',label:'Bass',kind:'BASS',start:2}]),sample:()=>'%s',beatData:()=>stored,storeBeats:s=>{stored=s;return true},exportLoop:(ext,s)=>wavData=s}
</script>"""%base64.b64encode(pcm).decode()
html=open('app/src/main/assets/Studio.html').read().replace('<body>','<body>'+mock).replace('<!--beat-kit-->',open('app/src/main/assets/BeatKit.html').read())
with sync_playwright() as pw:
 b=pw.chromium.launch(args=['--no-sandbox'])
 p=b.new_page(viewport={'width':360,'height':700});p.set_default_timeout(2300)
 errors=[];p.on('pageerror',lambda e: (errors.append(str(e)),print(e)))
 p.set_content(html)
 click=lambda s:p.locator(s).first.click()
 data=lambda:json.loads(p.evaluate('stored'))
 click('#kitTab');click('#kitAdd');click("#beatKit button:text-is('+ Add')");click('#kitGenerate')
 click('#kitQuick');click('#kitShelf summary');click('#kitNew');p.locator("#beatKit button:text-is('+ Add')").last.click()
 click('#kitSettings summary');p.locator('#kitBpm').fill('127')
 click('#kitSync');click("#beatKit button:text-is('Sync & play')")
 assert len(data()['beat']['tracks'])==2 and data()['beat']['bpm']==127 and data()['saved'][0]['beat']['bpm']==98
 click("#beatKit button:text-is('↶ Undo last change')");assert len(data()['beat']['tracks'])==1;click('#kitSync');click("#beatKit button:text-is('Sync & play')")
 click("#beatKit button:text-is('Lock')");before=data()['beat']['tracks'];click('#kitGenerate');after=data()['beat']['tracks']
 assert before[0]==after[0] and before[1]!=after[1]
 click('#kitWav');buf=base64.b64decode(p.evaluate('wavData'));assert buf[:4]==b'RIFF' and max(buf[44:])>0
 assert len(buf)==44+2*round(22050*240/127)
 assert int.from_bytes(buf[24:28],'little')==22050
 assert data()['saved'][0]['beat']['tracks'][0]==after[1] or data()['saved'][0]['beat']['tracks'][0]==before[1]
 click('#kitTracks summary');click("#beatKit button:text-is('Save layer')");click("#beatKit button:text-is('Layer WAV')")
 assert data()['saved'][0]['layer']==after[0]
 for w in [320,360,412,800]:
  p.set_viewport_size({'width':w,'height':700});assert p.evaluate('document.documentElement.scrollWidth')<=w
 p.set_viewport_size({'width':360,'height':700});click('#kitTracks summary');p.evaluate('window.scrollTo(0,0)');p.screenshot(path='phone.png')
 click('#tunesTab');click('#generate');click('#kitTab');click("#beatKit button:text-is('↶ Undo last change')")
 assert data()['beat']['tracks']==before
 saved=p.evaluate('stored')
 p.goto('about:blank');p.set_content(html.replace("let stored=''","let stored="+json.dumps(saved)).replace('/*incoming*/null',"'a'"))
 assert len(data()['beat']['tracks'])==3 and p.is_visible('#beatKit')
 click('#kitShelf summary')
 click("#beatKit button:text-is('+ Add layer')")
 assert len(data()['beat']['tracks'])==4
 assert data()['beat']['tracks'][3]==after[0]
 click("#beatKit button:text-is('Mute')")
 assert data()['beat']['tracks'][0]['mute']
 click('#kitGenerate')
 assert data()['beat']['tracks'][0]['mute']
 assert not errors
 print('passed')
