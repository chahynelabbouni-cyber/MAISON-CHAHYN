import sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
zin = zipfile.ZipFile(src)
with open(dst, 'wb') as f:
    zout = zipfile.ZipFile(f, 'w')
    for info in zin.infolist():
        data = zin.read(info.filename)
        ni = zipfile.ZipInfo(info.filename, date_time=(2024, 1, 1, 0, 0, 0))
        ni.compress_type = info.compress_type
        ni.external_attr = info.external_attr
        if ni.compress_type == zipfile.ZIP_STORED:
            align = 4096 if info.filename.endswith('.so') else 4
            hdr = 30 + len(info.filename.encode())
            pad = (-(f.tell() + hdr + 4)) % align
            ni.extra = b'\x35\xd9' + (pad + 2).to_bytes(2, 'little') + b'\0\0' + b'\0' * pad if False else (b'\xff\xff' + pad.to_bytes(2, 'little') + b'\0' * pad)
        zout.writestr(ni, data)
    zout.close()
z = zipfile.ZipFile(dst)
for i in z.infolist():
    if i.compress_type == zipfile.ZIP_STORED:
        off = i.header_offset + 30 + len(i.filename.encode()) + len(i.extra)
        assert off % 4 == 0, (i.filename, off)
print('aligned', dst)
