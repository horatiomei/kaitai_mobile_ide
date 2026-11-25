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
