import re,sys
seen=set(); calm=[];pre=[]
for l in open(sys.argv[1],encoding='utf8',errors='replace'):
    m=re.search(r'(\d\d:\d\d\.\d+)\s+\d+\s+\d+ \w \S+\s*: (.*)',l)
    if not m or m[2] in seen: continue
    seen.add(m[2]); x=m[2]
    q=re.search(r'stall (\d+) ride: (.*)',x)
    if q: (pre if 'preload' in q[2] else calm).append(int(q[1]))
    if re.search(r'rode|film |dropped|budget|turned|turn ready|map opened|FATAL|lost|v\d+$',x): print(m[1],x[:190])
print('stalls riding: while preloading',sorted(pre),'else',sorted(calm))
