"""Детальный разбор кадров протокола BMS."""
import struct
import sys
from collections import defaultdict

sys.path.insert(0, __file__.rsplit("\\", 1)[0])
from parse_btsnoop import parse, att_from_acl  # noqa


def collect(path):
    """Возвращает (запросы, ответы) как списки сырых payload'ов."""
    reqs, resp = [], []
    for ts, flags, pkt in parse(path):
        r = att_from_acl(pkt)
        if r is None:
            continue
        pb, att = r
        if not att:
            continue
        if att[0] == 0x52:  # Write Command
            reqs.append(att[3:])
        elif att[0] == 0x1B:  # Notification
            resp.append(att[3:])
    return reqs, resp


def dump(prefix, data):
    print(f"\n{prefix} len={len(data)}")
    for i in range(0, len(data), 16):
        chunk = data[i:i + 16]
        print(f"  {i:02X}: {chunk.hex(' ')}")


def main(path):
    reqs, resp = collect(path)
    print(f"запросов: {len(reqs)}  ответов: {len(resp)}")

    # --- уникальные запросы
    uniq_req = {}
    for r in reqs:
        uniq_req.setdefault(r.hex(), 0)
        uniq_req[r.hex()] += 1
    print("\n=== ЗАПРОСЫ ===")
    for k, n in uniq_req.items():
        print(f"  {k}  x{n}")

    # --- группируем ответы по типу (f001 / 2001)
    by_cmd = defaultdict(list)
    for r in resp:
        cmd = r[2:4].hex()
        by_cmd[cmd].append(r)

    for cmd, lst in by_cmd.items():
        print(f"\n=== ОТВЕТЫ cmd={cmd}: n={len(lst)}, длины={sorted({len(x) for x in lst})} ===")
        dump("первый", lst[0])

    # --- разбор ответа 2001: сравним несколько снимков
    lst = by_cmd.get("2001", [])
    if len(lst) >= 2:
        a, b = lst[0], lst[-1]
        print("\n=== ИЗМЕНЕНИЯ между первым и последним снимком (cmd 2001) ===")
        for i in range(min(len(a), len(b))):
            if a[i] != b[i]:
                print(f"  offset {i:02X}: {a[i]:02X} -> {b[i]:02X}")

    # --- попытка найти 6 напряжений ячеек: 6 подряд uint16 в диапазоне 1500..3500 мВ
    print("\n=== поиск 6 подряд uint16 (1500..3500 мВ) ===")
    if lst:
        d = lst[0]
        for off in range(0, len(d) - 12, 1):
            vals = struct.unpack_from("<6H", d, off)
            if all(1500 <= v <= 3500 for v in vals):
                print(f"  offset {off:02X}: {vals}  сумма={sum(vals)}")


if __name__ == "__main__":
    main(sys.argv[1])
