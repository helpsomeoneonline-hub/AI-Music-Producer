import sys,time,os,numpy as np,onnxruntime as o
o.set_default_logger_severity(3)
hw=lambda:[int(l.split()[1])//1024 for l in open('/proc/self/status') if l.startswith(('VmHWM','VmRSS'))]
SR=44100
def song(n):
    t=np.arange(n)/SR; r=np.random.default_rng(0); b=t%.5
    d=.5*np.sin(2*np.pi*50*b)*np.exp(-b*12)+.15*r.normal(size=n)*np.exp(-(t%.25)*60)
    m=.2*np.sin(2*np.pi*82.4*t)+.1*np.sin(2*np.pi*440*t)*np.exp(-b*4)
    return np.stack([d+m,d*.8+m*1.1]).astype('f')
W=np.hanning(4097)[:-1]
def spec(x):  # 2,L
    L=x.shape[1]; le=-(-L//1024); p=1536
    x=np.pad(x,((0,0),(p,p+le*1024-L)),'reflect'); x=np.pad(x,((0,0),(2048,2048)),'reflect')
    n=1+(x.shape[1]-4096)//1024
    z=np.stack([np.fft.rfft(x[:,i*1024:i*1024+4096]*W,axis=1) for i in range(n)],-1)/64
    return z[:,:-1,2:2+le]
def ispec(z,L): # ...,2048,T
    sh=z.shape[:-2]; z=z.reshape(-1,*z.shape[-2:]); le=z.shape[-1]
    z=np.pad(z,((0,0),(0,1),(2,2))); T=z.shape[-1]; N=4096+1024*(T-1)
    out=np.zeros((z.shape[0],N)); w=np.zeros(N)
    for i in range(T):
        out[:,i*1024:i*1024+4096]+=np.fft.irfft(z[:,:,i]*64,axis=1)*W; w[i*1024:i*1024+4096]+=W*W
    out=out/np.maximum(w,1e-8); out=out[:,2048+1536:2048+1536+L]
    return out.reshape(*sh,L)
if sys.argv[1]=='info':
    import onnx
    for s in ('78','39'):
        m=onnx.load(f's{s}.onnx')
        f=lambda v:(v.name,[d.dim_value or d.dim_param for d in v.type.tensor_type.shape.dim],v.type.tensor_type.elem_type)
        print(s,'IN',[f(v) for v in m.graph.input],'OUT',[f(v) for v in m.graph.output],'opset',[(x.domain,x.version) for x in m.opset_import],'nodes',len(m.graph.node),[(p.key,p.value) for p in m.metadata_props])
elif sys.argv[1]=='ref':
    s=o.SessionOptions(); s.enable_cpu_mem_arena=False
    x=o.InferenceSession('full.onnx',s); np.save('ref.npy',x.run(None,{'mix':song(343980)[None]})[0][0])
else:
    seg=sys.argv[2]; s=o.SessionOptions(); s.enable_cpu_mem_arena=sys.argv[3]=='1'; s.enable_mem_pattern=sys.argv[4]=='1'
    t=time.time(); x=o.InferenceSession(f's{seg}.onnx',s); lt=time.time()-t; lm=hw()
    ins={i.name:i.shape for i in x.get_inputs()}
    L=[v[-1] for v in ins.values() if len(v)==3][0]
    full=song(343980); mix=full[:,:L]; z=spec(mix); print('spec',z.shape)
    cac=np.stack([z.real,z.imag],-1)[None].astype('f')
    feed={k:(mix[None] if len(v)==3 else cac) for k,v in ins.items()}
    T=[]
    for _ in range(2): t=time.time(); r=x.run(None,feed); T.append(round(time.time()-t,1))
    m=hw(); print('OUT',[a.shape for a in r])
    f=[a for a in r if a.shape[-1]!=L][0]; tt=[a for a in r if a.shape[-1]==L][0]
    f=f.reshape(6,2,2,2048,-1); y=ispec(f[:,:,0]+1j*f[:,:,1],L)+tt.reshape(6,2,L)
    ref=np.load('ref.npy')[:,:,:L]
    print('per stem ref rms',[round(float(np.sqrt((a**2).mean())),4) for a in ref],'got',[round(float(np.sqrt((a**2).mean())),4) for a in y],'corr',[round(float((a*b).sum()/np.sqrt((a*a).sum()*(b*b).sum())),3) for a,b in zip(ref,y)])
    print('SEG',sys.argv[2:],'load',round(lt,1),'mem',lm,'run',T,'mem',m,'max diff',abs(y-ref).max(),'rel',np.sqrt(((y-ref)**2).mean()/(ref**2).mean()),'sum-vs-mix',np.sqrt(((y.sum(0)-mix)**2).mean()/(mix**2).mean()),'ref sum',np.sqrt(((ref.sum(0)-mix)**2).mean()/(mix**2).mean()))
