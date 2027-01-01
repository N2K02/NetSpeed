#!/usr/bin/env python3
"""Check own JNI architecture assets and ZIP alignment in actual signed APK."""
import json
import pathlib
import struct
import sys
import zipfile

APK = pathlib.Path(sys.argv[1])
ABI_MACHINE = {"arm64-v8a": 183, "armeabi-v7a": 40, "x86_64": 62, "x86": 3}
sizes = {}
with zipfile.ZipFile(APK) as apk, APK.open("rb") as raw:
    found = {info.filename for info in apk.infolist() if info.filename.endswith("/libnetspeed_meter.so")}
    expected = {f"lib/{abi}/libnetspeed_meter.so" for abi in ABI_MACHINE}
    assert found == expected, (found, expected)
    for abi, machine in ABI_MACHINE.items():
        info = apk.getinfo(f"lib/{abi}/libnetspeed_meter.so")
        elf = apk.read(info)
        assert elf[:4] == b"\x7fELF" and elf[5] == 1
        assert struct.unpack_from("<H", elf, 18)[0] == machine
        if elf[4] == 1:
            phoff = struct.unpack_from("<I",elf,28)[0]
            phentsize, phnum = struct.unpack_from("<HH",elf,42)
            align_offset, align_format = 28, "<I"
        else:
            assert elf[4] == 2
            phoff = struct.unpack_from("<Q",elf,32)[0]
            phentsize, phnum = struct.unpack_from("<HH",elf,54)
            align_offset, align_format = 48, "<Q"
        loads = []
        for i in range(phnum):
            p = phoff + i * phentsize
            if struct.unpack_from("<I",elf,p)[0] == 1:
                loads.append(struct.unpack_from(align_format,elf,p+align_offset)[0])
        assert loads and all(a>=16384 and a&(a-1)==0 for a in loads)
        if info.compress_type == zipfile.ZIP_STORED:
            raw.seek(info.header_offset+26)
            names, extra = struct.unpack("<HH", raw.read(4))
            assert (info.header_offset+30+names+extra)%16384==0
        assert len(elf) <= 512*1024, "unexpected app native size"
        sizes[abi] = {"raw":len(elf),"zip":info.compress_size,"load_alignment":loads}
print(json.dumps({"own_rust_bytes":sizes,"apk_bytes":APK.stat().st_size},sort_keys=True))
