#!/usr/bin/env python3
"""Deterministic fake kernel map/package service for the production shell policy."""
import json, os, pathlib, struct, sys
path = pathlib.Path(os.environ['SIXLIFE_TEST_STATE'])
data = json.loads(path.read_text())
a = sys.argv[1:]

def save(): path.write_text(json.dumps(data))
def result(x): print(json.dumps(x, separators=(',', ':')))
if a[0] == 'package':
    if data.get('package_unavailable'): sys.exit(1)
    print('package:android uid:1000')
    for name, uid in data['packages'].items(): print(f'package:{name} uid:{uid}')
    sys.exit()
if a[0] == '-j': a.pop(0)
assert a[0] == 'map'
op = a[1]
is_generation = 'generation' in a[a.index('pinned') + 1]
if op == 'show':
    result({'id': 49 if is_generation else data.get('map_id',43),
            'type': 'array' if is_generation else data.get('map_type','lpm_trie'),
            'bytes_key': 4 if is_generation else 28,
            'bytes_value': 8 if is_generation else 1})
    sys.exit()
pos = a.index('hex')+1
size = 4 if is_generation else 28
key = bytes.fromhex(''.join(a[pos:pos+size]))
if is_generation:
    if op == 'lookup':
        n=data.get('generation',0)
        result({'key':['0x00']*4,'value':[f'0x{b:02x}' for b in struct.pack('<Q',n)],'formatted':{'key':0,'value':n}})
    elif op == 'update':
        i=a.index('value')+2;data['generation']=int.from_bytes(bytes.fromhex(''.join(a[i:i+8])),'little');save()
    sys.exit()
assert len(key)==28 and struct.unpack_from('<I',key)[0]==32 and key[8:]==bytes(20)
uid=str(struct.unpack_from('<I',key,4)[0]);rules=data['rules']
if op == 'lookup':
    if uid not in rules: print('null');sys.exit(254)
    result({'key':[f'0x{b:02x}' for b in key],'value':[f'0x{rules[uid]:02x}']})
elif op=='update':
    if a[-1]=='noexist' and uid in rules:sys.exit(1)
    assert a[a.index('value')+2]=='01'
    rules[uid]=1;data['writes'].append(['add',uid]);save()
elif op=='delete':
    if uid not in rules:sys.exit(1)
    del rules[uid];data['writes'].append(['delete',uid]);save()
else:raise AssertionError(a)
