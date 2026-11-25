#!/usr/bin/env python3
"""引擎无界面测试:python3 test_engine.py"""
import sys
from pathlib import Path

import yaml

from ksy_engine import Interpreter, node_to_dict

ROOT = Path(__file__).parent
FORMATS = ROOT / "formats"
SAMPLES = ROOT / "samples"

ok_all = True


def check(name, cond, extra=""):
    global ok_all
    tag = "PASS" if cond else "FAIL"
    if not cond:
        ok_all = False
    print(f"[{tag}] {name} {extra}")


def parse(schema_path, data, formats_dir=FORMATS):
    sch = yaml.safe_load(Path(schema_path).read_text(encoding="utf-8"))
    return Interpreter(sch, data, formats_dir=formats_dir).parse()


def child(node, fid):
    for c in node.children:
        if c.id == fid:
            return c
    raise KeyError(f"{fid} not in {[c.id for c in node.children]}")


# 1) 演示格式:contents/enum/repeat-expr(C 除法)
root, err = parse(SAMPLES / "demo_custom.ksy", (SAMPLES / "demo_custom.bin").read_bytes())
check("demo_custom 无错误", err is None, str(err))
check("magic contents 通过", child(root, "magic").value == b"\xab\xcd")
check("version=1", child(root, "version").value == 1)
check("msg_type 枚举=data", child(root, "msg_type").enum_label == "data")
check("seq_num=42", child(root, "seq_num").value == 42)
rd = child(root, "readings")
check("readings 数组 2 个元素", len(rd.children) == 2, f"got {len(rd.children)}")
if rd.children:
    check("reading[0].value=25.5", rd.children[0].children[1].value == 25.5)
    check("reading[1].value=-13.25", rd.children[1].children[1].value == -13.25)

# 2) pcap(RAW):动态端序 switch + 枚举 case + repeat eos
root, err = parse(FORMATS / "network" / "pcap.ksy", (SAMPLES / "sample_raw.pcap").read_bytes())
check("pcap(raw) 无错误", err is None, str(err))
if err is None:
    check("magic 枚举=le_microseconds", child(root, "magic_number").enum_label == "le_microseconds")
    hdr = child(root, "hdr")
    check("version_major=2", child(hdr, "version_major").value == 2)
    check("network 枚举=raw", child(hdr, "network").enum_label == "raw")
    pkts = child(root, "packets")
    check("packets 1 个", len(pkts.children) == 1, f"got {len(pkts.children)}")
    pk = pkts.children[0]
    check("incl_len=44", child(pk, "incl_len").value == 44)
    body = child(pk, "body")
    check("body 44 字节(raw 无类型分支)", body.kind == "bytes" and body.size() == 44,
          f"kind={body.kind} size={body.size()}")

# 3) pcap(ETHERNET):跨文件 import 链 ethernet_frame -> ipv4_packet -> udp_datagram
root, err = parse(FORMATS / "network" / "pcap.ksy", (SAMPLES / "sample_eth.pcap").read_bytes())
check("pcap(eth) 无错误", err is None, str(err))
if err is None:
    pk = child(root, "packets").children[0]
    body = child(pk, "body")
    check("body 解析为 ethernet_frame", body.type_label == "ethernet_frame", body.type_label)
    if body.kind == "struct":
        eth_payload = None
        for c in body.children:
            if c.id == "ethertype":
                check("ethertype 枚举=ipv4", c.enum_label == "ipv4" or c.value == 0x0800,
                      f"{c.value} {c.enum_label}")
        # ether 数据载荷字段名因 ksy 版本而异,查找任意 46 字节的 struct/bytes 子节点
        cand = [c for c in body.children if c.size() == 44]
        check("找到 44 字节 IP 载荷", bool(cand), str([c.id for c in body.children]))

# 4) udp_datagram 独立解析
udp_seg = (SAMPLES / "sample_raw.pcap").read_bytes()
# 从 raw pcap 里抠出 UDP 段:包数据从 24+16=40 开始,IP 头 20 字节
root, err = parse(FORMATS / "network" / "udp_datagram.ksy", udp_seg[60:])
check("udp_datagram 无错误", err is None, str(err))
if err is None:
    check("src_port=8888", child(root, "src_port").value == 8888)
    check("dst_port=9999", child(root, "dst_port").value == 9999)
    check("length=24", child(root, "length").value == 24)
    check("body 16 字节", child(root, "body").size() == 16)

# 5) 截断数据 -> 报错但保留部分树
root, err = parse(SAMPLES / "demo_custom.ksy", (SAMPLES / "demo_custom.bin").read_bytes()[:6])
check("截断数据报错", err is not None and "不足" in str(err) or err, str(err))
check("部分树保留(magic)", child(root, "magic") is not None)

# 6) JSON 导出
d = node_to_dict(child(parse(SAMPLES / "demo_custom.ksy",
                            (SAMPLES / "demo_custom.bin").read_bytes())[0], "readings"))
check("node_to_dict 数组", d.get("value") == "[2 items]" and len(d.get("children", [])) == 2)

print()
print("结果:", "全部通过 ✅" if ok_all else "存在失败 ❌")
sys.exit(0 if ok_all else 1)
