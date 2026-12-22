"""把识谱结果与人工读出的标准答案逐音对照。用法: omrcheck.py <musicxml>"""
import sys, xml.etree.ElementTree as T
from difflib import SequenceMatcher
R=["F#5/8 G5 A5 G5 F5/4 E5","D#5/8 E5 F5 E5 D5/4 C5","C#5/4 D5 C#5 D5","D#5/4 E5 E5/2","A5/8 G5 F#5 G5 C6/4 G5","F5/8 E5 D#5 E5 G5/4 E5","D5/4 B5 A5 F#5","A5/4 G5 G5/2"]
C="C3/8 G3 E3 G3 C3 G3 E3 G3"
L=[C,C,"B2/8 G3 F3 G3 B2 G3 F3 G3",C,C,C,"D3/8 B3 G3 B3 D3 C4 A3 C4","G3/8 D4 B3 D4 G3/2"]
def bars(x):
    out=[]
    for b in x:
        d=None; m=[]
        for t in b.split():
            p=t.split('/'); d=4/int(p[1]) if len(p)>1 else d; m.append((p[0],d))
        out.append(m)
    return out
truth=[bars(R),bars(L)]
def load(f):
    root=T.parse(f).getroot(); staves={}; info={'反复':0,'指法':0,'连线':0,'拍号':[],'力度':[],'小节数':[]}
    base=0
    for part in root.findall('part'):
        div=1; ms=part.findall('measure'); info['小节数'].append(len(ms)); nst=1
        for mi,m in enumerate(ms):
            for e in m:
                if e.tag=='attributes':
                    if e.find('divisions') is not None: div=int(e.find('divisions').text)
                    if e.find('staves') is not None: nst=int(e.find('staves').text)
                    if e.find('time') is not None: info['拍号'].append(e.findtext('time/beats')+'/'+e.findtext('time/beat-type'))
                if e.tag=='barline' and e.find('repeat') is not None: info['反复']+=1
                if e.tag=='direction': info['力度']+= [x.tag for d in e.iter('dynamics') for x in d]
                if e.tag=='note':
                    info['指法']+=len(list(e.iter('fingering'))); info['连线']+=sum(1 for s in e.iter('slur') if s.get('type')=='start')
                    if e.find('pitch') is None: continue
                    st=base+int(e.findtext('staff') or 1)-1
                    a=int(float(e.findtext('pitch/alter') or 0)); n=e.findtext('pitch/step')+('#'*a if a>0 else 'b'*-a)+e.findtext('pitch/octave')
                    staves.setdefault(st,{}).setdefault(mi,[]).append((n,float(e.findtext('duration') or 0)/div))
        base+=nst
    return staves,info
staves,info=load(sys.argv[1]); print(info,'谱表',len(staves))
tot=hit=ph=0
for s in range(2):
    got=staves.get(s,{}); n=max([len(truth[s])]+[k+1 for k in got])
    for i in range(n):
        t=truth[s][i] if i<len(truth[s]) else []; g=got.get(i,[])
        a=sum(b.size for b in SequenceMatcher(None,t,g,False).get_matching_blocks()); p=sum(b.size for b in SequenceMatcher(None,[x[0] for x in t],[x[0] for x in g],False).get_matching_blocks())
        tot+=len(t); hit+=a; ph+=p
        if a!=len(t) or len(g)!=len(t): print('右手' if s==0 else '左手','第',i+1,'小节\n   应为',' '.join(f'{x}:{d:g}' for x,d in t),'\n   识别',' '.join(f'{x}:{d:g}' for x,d in g))
print(f'音高 {ph}/{tot} = {ph/tot:.1%}   音高和时值都对 {hit}/{tot} = {hit/tot:.1%}')
