#!/usr/bin/env python3
"""Gera stubs JNI (retorno padrão) para os métodos nativos que o Java da libdatachannel do Nukkit
declara mas que a biblioteca Android do upstream não exporta. Uso: gen_stubs.py <exports.txt> <saida.c> <javap.txt>"""
import re, sys

exports = set(l.strip().split()[-1] for l in open(sys.argv[1]) if 'Java_' in l)
out = open(sys.argv[2], 'w')
out.write('#include <jni.h>\n#include <stddef.h>\n\n')

def mangle(s):
    r = ''
    for ch in s:
        if ch == '/': r += '_'
        elif ch == '_': r += '_1'
        elif ch == ';': r += '_2'
        elif ch == '[': r += '_3'
        elif ch.isalnum() and ord(ch) < 128: r += ch
        else: r += '_0%04x' % ord(ch)
    return r

def ctype(d):
    return {'Z': 'jboolean', 'B': 'jbyte', 'C': 'jchar', 'S': 'jshort', 'I': 'jint', 'J': 'jlong',
            'F': 'jfloat', 'D': 'jdouble', 'V': 'void'}.get(d, 'jobject')

def parse_desc(desc):
    m = re.match(r'\((.*)\)(.*)', desc)
    args, ret = m.group(1), m.group(2)
    res = []
    i = 0
    while i < len(args):
        j = i
        while args[j] == '[': j += 1
        if args[j] == 'L': j = args.index(';', j)
        res.append(args[i:j + 1])
        i = j + 1
    return res, ret

cls = None
name = None
missing = 0
total = 0
for line in open(sys.argv[3]):
    m = re.match(r'^(?:public |final |abstract )*(?:class|interface|enum) ([\w.$]+)', line.strip()) if not line.startswith(' ') else None
    if m:
        cls = m.group(1)
        continue
    m = re.match(r'^\s+[\w ]*native [\w.$\[\]<>, ?]+ (\w+)\(', line)
    if m:
        name = m.group(1)
        continue
    m = re.match(r'^\s+descriptor: (\(.*)', line)
    if m and name and cls:
        args, ret = parse_desc(m.group(1))
        sym = 'Java_' + mangle(cls.replace('.', '/')) + '_' + mangle(name)
        total += 1
        name = None
        if sym in exports or any(e.startswith(sym + '__') for e in exports):
            continue
        missing += 1
        params = ', '.join(['JNIEnv *env', 'jobject self'] + ['%s a%d' % (ctype(a), i) for i, a in enumerate(args)])
        body = '' if ret == 'V' else ('    return NULL;\n' if ctype(ret) == 'jobject' else '    return 0;\n')
        out.write('JNIEXPORT %s JNICALL %s(%s) {\n    (void)env; (void)self;\n%s}\n\n' % (ctype(ret), sym, params, body))
        sys.stderr.write('stub: %s %s\n' % (cls, sym))
sys.stderr.write('natives no Java: %d, sem símbolo: %d\n' % (total, missing))
