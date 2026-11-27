#!/usr/bin/env python3
"""生成 samples/ 下的演示二进制文件(确定性构造,可重复运行)。"""
import struct
from pathlib import Path

ROOT = Path(__file__).parent.parent
SAMPLES = ROOT / "app/src/main/assets/samples"
SAMPLES.mkdir(exist_ok=True)

# --------------------------------------------------------------- demo_custom
demo = bytearray()
demo += b"\xAB\xCD"                     # magic
demo += b"\x01"                         # version
demo += b"\x02"                         # msg_type = data (enum 2)
demo += struct.pack("<H", 42)           # seq_num
demo += struct.pack("<H", 10)           # payload_len = 10 字节
demo += b"\x01" + struct.pack("<f", 25.5)     # reading 1
demo += b"\x02" + struct.pack("<f", -13.25)   # reading 2
assert len(demo) == 18
(SAMPLES / "demo_custom.bin").write_bytes(demo)

demo_ksy = """\
meta:
  id: demo_custom
  title: 自定义传感器数据包(演示)
  endian: le
doc: |
  演示格式,对应 samples/demo_custom.bin:
  魔数 AB CD + 版本 + 消息类型(枚举)+ 序号 + 载荷长度 + 读数数组。
  特意用到:contents 校验 / enum / C 风格除法的 repeat-expr。
seq:
  - id: magic
    contents: [0xAB, 0xCD]
  - id: version
    type: u1
  - id: msg_type
    type: u1
    enum: msg_type
  - id: seq_num
    type: u2
  - id: payload_len
    type: u2
  - id: readings
    type: reading
    repeat: expr
    repeat-expr: payload_len / 5
types:
  reading:
    seq:
      - id: sensor_id
        type: u1
      - id: value
        type: f4
enums:
  msg_type:
    1: config
    2: data
    3: heartbeat
"""
(SAMPLES / "demo_custom.ksy").write_text(demo_ksy, encoding="utf-8")

# ------------------------------------------------------------------- pcap(s)
PAYLOAD = b"CUSTOM-PAYLOAD01"          # 16 字节自定义载荷


def ipv4_udp_packet() -> bytes:
    udp = struct.pack(">HHHH", 8888, 9999, 8 + len(PAYLOAD), 0) + PAYLOAD
    ip = struct.pack(">BBHHHBBH4s4s",
                     0x45, 0, 20 + len(udp), 1, 0,
                     64, 17, 0,
                     bytes([192, 168, 1, 2]), bytes([192, 168, 1, 10])) + udp
    return ip


def pcap(network: int, body: bytes) -> bytes:
    out = bytearray()
    out += bytes([0xD4, 0xC3, 0xB2, 0xA1])          # LE / microseconds 魔数
    out += struct.pack("<HHIIII", 2, 4, 0, 0, 65535, network)
    out += struct.pack("<IIII", 1700000000, 123456, len(body), len(body))
    out += body
    return bytes(out)


# RAW(101):IP 报文直接作为包数据
(SAMPLES / "sample_raw.pcap").write_bytes(pcap(101, ipv4_udp_packet()))

# ETHERNET(1):以太网帧 -> IPv4 -> UDP
eth = bytes([0x66, 0x55, 0x44, 0x33, 0x22, 0x11,
             0x11, 0x22, 0x33, 0x44, 0x55, 0x66]) + struct.pack(">H", 0x0800)
(SAMPLES / "sample_eth.pcap").write_bytes(pcap(1, eth + ipv4_udp_packet()))

print("生成完成:", *[f"{p.name} ({p.stat().st_size} B)" for p in sorted(SAMPLES.iterdir())])
