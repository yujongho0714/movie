import subprocess,re,time,os,xml.etree.ElementTree as ET
os.makedirs('out',exist_ok=True)
def sh(*a,b=False): 
    r=subprocess.run(['adb',*a],capture_output=True); return r.stdout if b else (r.stdout+r.stderr).decode('utf8','ignore')
def S(c): return sh('shell',c)
n=0
def shot(t):
    global n; n+=1; open(f'out/{n:02d}_{t}.png','wb').write(sh('exec-out','screencap','-p',b=True))
def dump():
    for _ in range(8):
        S('uiautomator dump /sdcard/u.xml'); x=sh('exec-out','cat','/sdcard/u.xml',b=True).decode('utf8','ignore')
        try: return [(e.get('text'),e.get('class'),list(map(int,re.findall(r'-?\d+',e.get('bounds')))),e.get('enabled')) for e in ET.fromstring(x).iter('node')]
        except Exception: time.sleep(1)
    raise SystemExit('dump')
def find(t,ex=False):
    for q in dump():
        if (q[0]==t if ex else t in (q[0] or '')): return q
def tap(t,ex=False,wait=1.2):
    for _ in range(6):
        q=find(t,ex)
        if q: break
        time.sleep(1)
    else: shot('FAIL_'+t); print('없음:',t,[a[0] for a in dump() if a[0]]); print(S('logcat -d -t 300 AndroidRuntime:E KidSplit:V *:S')); raise SystemExit(1)
    b=q[2]; S(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(wait)
W=1080
def now():
    for q in dump():
        m=re.match(r'(\d+):(\d+)\.(\d) / (\d+):(\d+)\.(\d)',q[0] or '')
        if m: g=list(map(int,m.groups())); return g[0]*60000+g[1]*1000+g[2]*100, g[3]*60000+g[4]*1000+g[5]*100
def go(t,span):
    d=S('wm density'); den=int(re.findall(r'(\d+)',d)[-1])/160
    for _ in range(12):
        c,tot=now(); dx=(t-c)/span*W
        if abs(t-c)<=100: break
        dx=max(-450,min(450,dx)); y=[q[2] for q in dump() if q[1]=='android.view.View' and abs((q[2][3]-q[2][1])-132*den)<6][0]; y=y[1]+int(60*den)
        x0=int(540+dx/2); x1=int(540-dx/2); S(f'input motionevent DOWN {x0} {y}; input motionevent MOVE {(x0+x1)//2} {y}; input motionevent MOVE {x1} {y}; sleep 0.4; input motionevent MOVE {x1} {y}; input motionevent UP {x1} {y}'); time.sleep(0.8)
    print('시간',now()); 
f='/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf'
def seg(c,l,d,i): return f"color=c={c}:s=1280x720:r=30:d={d},drawtext=fontfile={f}:text='{l} %{{pts\\:hms}}':fontsize=140:fontcolor=white:x=(w-tw)/2:y=(h-th)/2[v{i}]"
fc=';'.join([seg('red','A',6,0),seg('blue','B',6,1),seg('red','A',5,2),seg('green','C',7,3)])+';[v0][v1][v2][v3]concat=n=4:v=1:a=0[v]'
subprocess.run(['ffmpeg','-y','-v','error','-filter_complex',fc,'-f','lavfi','-i','sine=440:d=24','-map','[v]','-map','0:a','-c:v','libx264','-pix_fmt','yuv420p','-g','30','-b:v','4M','-c:a','aac','t.mp4'],check=True)
sh('root'); time.sleep(3); sh('wait-for-device'); S('settings put global hide_error_dialogs 1'); time.sleep(45)
print(sh('install','-g','app/build/outputs/apk/debug/app-debug.apk'))
S('mkdir -p /sdcard/DCIM/Camera'); print(sh('push','t.mp4','/sdcard/DCIM/Camera/t.mp4')); S('chmod 666 /sdcard/DCIM/Camera/t.mp4')
S('content call --uri content://media --method scan_volume --arg external_primary'); time.sleep(3)
q=S('content query --uri content://media/external/video/media --projection _id:_display_name'); print(q); vid=re.search(r'_id=(\d+)',q).group(1)
src=f'content://media/external/video/media/{vid}'
names='[\\"김도윤\\",\\"박서연\\",\\"이하준\\",\\"가온유\\",\\"최하람(유치부)\\"]'
def start(x): print(S(f'am start -n kr.jungdo.video/.KidSplitActivity {x} --es kind 태권도 --es names "{names}"')); time.sleep(5)
start('--es splitUri '+src); shot('start')
go(6000,24000); shot('head'); tap('분할 ('); shot('names'); tap('김도윤',True); shot('ask'); tap('찾아볼게요'); 
go(6000,22500); tap('여기부터',True); go(11000,22500); tap('여기까지',True,wait=1.5); shot('found'); tap('에 추가'); shot('ask2')
# 중간에 앱이 꺼진 것처럼
S('am force-stop kr.jungdo.video'); time.sleep(1); pid=re.search(r'(s\d+)\.json',S('ls /data/data/kr.jungdo.video/files/kidsplit')).group(1); start('--es pid '+pid); shot('resume')
tap('없어요, 편집하기'); shot('edit'); print('도윤',now()); tap('완료',True,wait=3); shot('head2'); print('남음',now())
go(6000,13000); tap('분할 ('); tap('박서연',True); tap('없어요, 편집하기'); 
# 편집: 앞 1초 지우기
go(1000,7500); tl=[q for q in dump()]; bs=sorted([q[2] for q in tl if q[1]=='android.view.View' and q[2][1]>1900],key=lambda b:b[0]); print(bs)
bs=[b for b in bs if b[2]-b[0]<400]; b=bs[2]; S(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1); shot('edit_front'); print('서연',now()); tap('완료',True); shot('trim_ask'); tap('필요 없어요')
print('남음',now()); go(now()[1],8750); shot('last'); tap('끝까지 한 아이'); 
tap('이름 찾기'); S('input text zz'); time.sleep(1.5); shot('search_kb'); S('input keyevent 67 67'); S('input keyevent 4'); time.sleep(1); shot('kb_closed')
tap('이하준',True); shot('edit3'); tap('완료',True,wait=2); shot('done1')
for _ in range(40):
    if find('모두 이름대로 저장'): break
    time.sleep(3)
shot('done2')
print(S('find /sdcard/Movies -name "*.mp4"')); print(S('cat /data/data/kr.jungdo.video/files/kidsplit/*.json')[-1500:])
def pull():
    i=0
    for l in S('find /sdcard/Movies -name "*.mp4"').split('\n'):
        l=l.strip()
        if not l: continue
        i+=1; o=f'out/k{i}.mp4'; sh('pull',l,o)
        d=subprocess.run(['ffprobe','-v','error','-show_entries','format=duration:stream=codec_name,width,height','-of','csv=p=0',o],capture_output=True,text=True).stdout.replace('\n',' ')
        subprocess.run(['ffmpeg','-y','-v','error','-i',o,'-vf','fps=1,scale=200:-1,tile=12x1','-frames:v','1',f'out/k{i}.png']); print(l,'→',d)
pull()
# 되돌리기: 저장한 영상이 지워지고 남은 영상으로 돌아오는지
tap('이하준',True); shot('kid'); tap('되돌리기',True,wait=2); print('되돌린 뒤 남음',now()); print(S('find /sdcard/Movies -name "*.mp4"')); shot('undone')
# 앞에서 저장한 아이에 이어 붙이기
go(now()[1],8750); tap('끝까지 한 아이'); shot('names2'); tap('김도윤',False); print('이어 붙인 도윤',now()); shot('merge'); tap('완료',True,wait=2)
for _ in range(40):
    if find('모두 이름대로 저장'): break
    time.sleep(3)
pull(); tap('끝내기'); 

# 폰 카메라처럼: HEVC, 세로로 찍어 돌려 놓은 영상. 재생하다가 자르기, 지운 곳 돌려놓기
subprocess.run(['ffmpeg','-y','-v','error','-i','t.mp4','-t','10','-c:v','libx265','-tag:v','hvc1','-c:a','copy','h0.mp4']); subprocess.run(['ffmpeg','-y','-v','error','-display_rotation','90','-i','h0.mp4','-c','copy','h.mp4'])
sh('push','h.mp4','/sdcard/DCIM/Camera/h.mp4'); S('chmod 666 /sdcard/DCIM/Camera/h.mp4'); S('content call --uri content://media --method scan_volume --arg external_primary'); time.sleep(3)
vid=[m for m in re.findall(r'_id=(\d+), _display_name=h.mp4',S('content query --uri content://media/external/video/media --projection _id:_display_name'))][0]
start('--es splitUri content://media/external/video/media/'+vid); 
d=[q for q in dump() if q[1]=='android.view.View']; den=int(re.findall(r'(\d+)',S('wm density'))[-1])/160
b=[q[2] for q in d if abs(q[2][3]-q[2][1]-44*den)<4][0]; pt=f'{(b[0]+b[2])//2} {(b[1]+b[3])//2}'; S('input tap '+pt); time.sleep(4); S('input tap '+pt); time.sleep(1); print('재생 뒤',now()); shot('hevc_play')
go(8000,10000); tap('분할 ('); tap('가온유',True); tap('없어요, 편집하기'); go(6000,8000)
bs=sorted([q[2] for q in dump() if q[1]=='android.view.View' and q[2][1]>1900 and q[2][2]-q[2][0]<400]); b=bs[3]; S(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1); print('뒷부분 지움',now())
tap('완료',True); tap('돌려놓기',True,wait=3); print('돌려놓은 뒤 남음 (4초여야 함)',now()); shot('back'); go(now()[1],5000); tap('끝까지 한 아이'); tap('아무도 안 나와요',wait=2); shot('dropped')
for _ in range(40):
    if find('모두 이름대로 저장'): break
    time.sleep(3)
pull(); tap('끝내기')
S('am start -n kr.jungdo.video/.MainActivity'); time.sleep(12)
if find('나중에'): tap('나중에')
tap('나누기',True,wait=3); shot('tab'); tap('열어 보기',wait=4); shot('reopen')
print('원본',S('ls -l /sdcard/DCIM/Camera')); print(S('logcat -d AndroidRuntime:E KidSplit:V *:S')[-3000:]); print('끝까지 됨')
