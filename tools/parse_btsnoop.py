"""Разбор btsnoop_hci.log: HCI ACL -> L2CAP -> ATT (write/notify/read).

Использование:  python parse_btsnoop.py <btsnoop_hci.log> [--all]
Без --all печатаются только ATT-пакеты (без connection/scanning служебки).
"""
import struct
import sys

ATT_OPCODES = {
    0x01: "Error Response",
    0x02: "Exchange MTU Request",
    0x03: "Exchange MTU Response",
    0x04: "Find Information Request",
    0x05: "Find Information Response",
    0x06: "Find By Type Value Request",
    0x07: "Find By Type Value Response",
    0x08: "Read By Type Request",
    0x09: "Read By Type Response",
    0x0A: "Read Request",
    0x0B: "Read Response",
    0x0C: "Read Blob Request",
    0x0D: "Read Blob Response",
    0x0E: "Read Multiple Request",
    0x0F: "Read Multiple Response",
    0x10: "Read By Group Type Request",
    0x11: "Read By Group Type Response",
    0x12: "Write Request",
    0x13: "Write Response",
    0x16: "Prepare Write Request",
    0x17: "Prepare Write Response",
    0x18: "Execute Write Request",
    0x19: "Execute Write Response",
    0x1B: "Handle Value Notification",
    0x1D: "Handle Value Indication",
    0x1E: "Handle Value Confirmation",
    0x20: "Read Multiple Variable Request",
    0x21: "Read Multiple Variable Response",
    0x52: "Write Command",
    0xD2: "Signed Write Command",
}

# HCI packet types (H4)
HCI_CMD = 0x01
HCI_ACL = 0x02
HCI_SCO = 0x03
HCI_EVT = 0x04


def parse(path):
    b = open(path, "rb").read()
    if b[:8] != b"btsnoop\x00":
        raise SystemExit("не btsnoop-файл")
    ver, datalink = struct.unpack(">II", b[8:16])
    off = 16
    out = []
    while off + 24 <= len(b):
        olen, ilen, flags, drops, ts = struct.unpack(">IIIIQ", b[off:off + 24])
        pkt = b[off + 24: off + 24 + ilen]
        off += 24 + ilen
        out.append((ts, flags, pkt))
    return out


def att_from_acl(pkt):
    """Возвращает (handle, att_bytes) или None."""
    if len(pkt) < 5 or pkt[0] != HCI_ACL:
        return None
    # pkt[1:3] = handle+PB/BC flags, pkt[3:5] = data total length
    handle_flags = struct.unpack("<H", pkt[1:3])[0]
    pb = (handle_flags >> 12) & 0xF
    acl_len = struct.unpack("<H", pkt[3:5])[0]
    l2cap = pkt[5:5 + acl_len]
    if len(l2cap) < 4:
        return None
    l2_len, cid = struct.unpack("<HH", l2cap[:4])
    if cid != 0x0004:  # ATT
        return None
    return pb, l2cap[4:4 + l2_len]


def main():
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    path = sys.argv[1]
    show_all = "--all" in sys.argv

    packets = parse(path)
    print(f"пакетов в файле: {len(packets)}")

    att_count = 0
    for i, (ts, flags, pkt) in enumerate(packets):
        if not pkt:
            continue
        t = pkt[0]
        if t == HCI_EVT:
            if show_all:
                print(f"{i:4d} EVT  {pkt[1:].hex(' ')}")
            continue
        if t != HCI_ACL:
            continue
        res = att_from_acl(pkt)
        if res is None:
            continue
        pb, att = res
        if not att:
            continue
        op = att[0]
        name = ATT_OPCODES.get(op, f"op 0x{op:02X}")
        direction = "->" if pb in (0x0, 0x2) else "<-"  # 0/2 = host->controller
        att_count += 1
        print(f"{i:4d} {direction} {name:24s} {att.hex(' ')}")
    print(f"ATT-пакетов: {att_count}")


if __name__ == "__main__":
    main()
