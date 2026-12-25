#!/usr/bin/env python3
"""从 kX 源码（kxproject/kx-audio-driver，GPL-2 或更高）的 da_*.cpp / *_dsp.h 提取微码表，
生成 app/src/main/assets/kxfx/microcode.json。用法：gen_microcode.py <ref-kx 根目录> <输出 json>
只提取寄存器表（名称/编号/类型/初值）、指令表与 TRAM 大小、原版权字符串；不复制其余代码。"""
import os, re, sys, json
root, out = sys.argv[1], sys.argv[2]
want = None
if len(sys.argv) > 3:
    want = set(g.lower() for g in open(sys.argv[3]).read().split())
def strip_comments(t):
    t = re.sub(r'/\*.*?\*/', '', t, flags=re.S)
    return re.sub(r'//[^\n]*', '', t)
def ev(tok, defs):
    tok = tok.strip().rstrip('uUlL')
    if tok in defs: return ev(defs[tok], defs)
    tok2 = re.sub(r'\b([A-Za-z_]\w*)\b', lambda m: '(' + defs[m.group(1)] + ')' if m.group(1) in defs else m.group(1), tok)
    for fnm, base in FUNCS.items():
        tok2 = re.sub(r'\b' + fnm + r'\s*\(([^)]*)\)', lambda m, b=base: '(%d+(%s))' % (b, m.group(1)), tok2)
    tok2 = re.sub(r'\b(0x[0-9a-fA-F]+|\d+)[uUlL]+\b', r'\1', tok2)
    return int(eval(tok2, {}, {})) & 0xffffffff
OPS = ['MACS','MACS1','MACW','MACW1','MACINTS','MACINTW','ACC3','MACMV','ANDXOR','TSTNEG','LIMIT','LIMIT1','LOG','EXP','INTERP','SKIP']
GLOBAL = {o: str(i) for i, o in enumerate(OPS)}
GLOBAL.update(MACSN='1', MACWN='3', LIMITN='11')
CONSTS = ['0','1','2','3','4','8','10','20','100','10000','80000','10000000','20000000','40000000','80000000','7fffffff','ffffffff','fffffffe','c0000000','4f1bbcdc','5a7ef9db','00100000']
for i, c in enumerate(CONSTS): GLOBAL['C_' + c] = hex(0x2040 + i)
GLOBAL.update(ACCUM='0x2056', CCR='0x2057', NOISE1='0x2058', NOISE2='0x2059', IRQREG='0x205a', DBAC='0x205b', C_1F='0x206b')
FUNCS = {'KX_IN': 0x2200, 'KX_OUT': 0x2300, 'KX_FX': 0x2400, 'KX_FX2': 0x2500, 'KX_E32IN': 0x2600, 'KX_E32OUT': 0x2700}
res = {}
for dp, dn, fn in os.walk(root):
    for f in fn:
        if not (f.endswith('.cpp') or f.endswith('.h')): continue
        p = os.path.join(dp, f)
        try: raw = open(p, encoding='latin1').read()
        except Exception: continue
        if '_code' not in raw or 'dsp_register_info' not in raw: continue
        t = strip_comments(raw)
        defs = dict(re.findall(r'#define\s+(\w+)\s+([^\n]+)', t))
        defs = {k: v.strip() for k, v in defs.items() if not k.startswith('_') or k.startswith('_')}
        defs.update(GLOBAL)
        for m in re.finditer(r'(\w+?)_guid\s*=\s*"([0-9a-fA-F-]{36})"', t):
            pre, guid = m.group(1), m.group(2).lower()
            if want is not None and guid not in want: continue
            mi = re.search(r'\b' + re.escape(pre) + r'_info\s*\[\s*\]\s*=\s*\{(.*?)\};', t, re.S)
            mc = re.search(r'\b' + re.escape(pre) + r'_code\s*\[\s*\]\s*=\s*\{(.*?)\};', t, re.S)
            if not mi or not mc: continue
            try:
                info = []
                body = re.sub(r'(?<![\w])_(?=\s)', '0xFFFF,', mi.group(1))
                for e in re.finditer(r'\{\s*"([^"]*)"\s*,([^}]*)\}', body):
                    v = [ev(x, defs) for x in e.group(2).split(',') if x.strip()]
                    info.append([e.group(1), v[0], v[1], v[3] if len(v) > 3 else 0])
                code = []
                for e in re.finditer(r'\{([^{}]*)\}', mc.group(1)):
                    v = [ev(x, defs) for x in e.group(1).split(',') if x.strip()]
                    if len(v) == 5: code.append(v)
                def num(name):
                    mm = re.search(r'\b' + re.escape(pre) + name + r'\s*=\s*([^,;]+)', t)
                    if not mm: return 0
                    x = mm.group(1).strip()
                    x = re.sub(r'\b' + re.escape(pre) + r'_itramsize\b', '0', x)
                    try: return ev(x, defs)
                    except Exception: return 0
                def s(name):
                    mm = re.search(r'\b' + re.escape(pre) + name + r'\s*=\s*"([^"]*)"', t)
                    return mm.group(1) if mm else ''
                rec = dict(guid=guid, name=s('_name'), copyright=s('_copyright') or 'kX Project',
                           comment=s('_comment'), src=os.path.relpath(p, root), itram=num('_itramsize'), xtram=num('_xtramsize'),
                           info=info, code=code)
                if guid in res and len(res[guid]['code']) >= len(code): continue
                res[guid] = rec
            except Exception as ex:
                print('skip', p, pre, ex, file=sys.stderr)
for k, r in res.items():
    if not r['name']:
        mm = re.search(r'_name\s*=\s*(\w+)_name', open(os.path.join(root, r['src']), encoding='latin1').read())
        if mm:
            for r2 in res.values():
                if r2['src'] == r['src'] and r2['name']: r['name'] = r2['name']
os.makedirs(os.path.dirname(out), exist_ok=True)
def clean(x): return x.replace('|', '/').replace('\n', ' ').encode('ascii', 'replace').decode()
with open(out, 'w') as f:
    f.write('# MicMask kX 机架微码表（tools/kx/gen_microcode.py 自动生成，勿手改）。\n')
    f.write('# Microcode tables extracted from kX Project (kxproject/kx-audio-driver), GNU GPL v2 or (at your option) any later version;\n')
    f.write('# distributed here under GPL-3.0. Copyright (c) Eugene Gavrilov, kX Project and the respective plugin authors (see each P line).\n')
    f.write('# P guid|name|itram|xtram|source|copyright ; I name|num|type|init (hex) ; C op r a x y (hex)\n')
    for k in sorted(res):
        r = res[k]
        f.write('P %s|%s|%d|%d|%s|%s\n' % (k, clean(r['name']), r['itram'], r['xtram'], r['src'], clean(r['copyright'])))
        for n, num, t, v in r['info']: f.write('I %s|%x|%x|%x\n' % (clean(n), num, t, v))
        for c in r['code']: f.write('C %x %x %x %x %x\n' % tuple(c))
print(len(res), 'plugins')
