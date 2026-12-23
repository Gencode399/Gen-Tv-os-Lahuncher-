import sys
from minidump.minidumpfile import MinidumpFile
m = MinidumpFile.parse(sys.argv[1])
def where(a):
    for x in m.modules.modules:
        if x.baseaddress <= a < x.endaddress: return "%s+%x" % (x.name.split("/")[-1], a - x.baseaddress)
for r in m.exception.exception_records:
    print("CRASH", r.ExceptionRecord.ExceptionCode, hex(r.ExceptionRecord.ExceptionAddress), where(r.ExceptionRecord.ExceptionAddress), "thread", r.ThreadId)
    t = [t for t in m.threads.threads if t.ThreadId == r.ThreadId][0]
    rd = m.get_reader().get_buffered_reader()
    st = t.Stack; base = st.StartOfMemoryRange; n = st.MemoryLocation.DataSize
    rd.move(base); b = rd.read(min(n, 65536))
    c = 0
    for i in range(0, len(b) - 8, 8):
        w = where(int.from_bytes(b[i:i+8], "little"))
        if w and ".so" in w or w and "qemu" in w:
            print("  ", w); c += 1
            if c > 60: break
