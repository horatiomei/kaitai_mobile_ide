/// 引擎回归测试(python 版 test_engine.py 的 Dart 移植):
/// dart test test/engine_test.dart
import 'dart:io';
import 'dart:typed_data';

import 'package:kaitai_ide_mobile/engine/ksy_engine.dart';
import 'package:kaitai_ide_mobile/engine/node.dart';
import 'package:test/test.dart';

const fmt = 'assets/formats';
const smp = 'assets/samples';

Interpreter makeItp(String schemaPath, Uint8List data) {
  final text = File(schemaPath).readAsStringSync();
  final schema = loadKsy(text);
  return Interpreter(schema, data, loader: (p) {
    final f = File('$fmt/$p.ksy');
    return f.existsSync() ? f.readAsStringSync() : null;
  });
}

ParseResult parseFile(String schemaPath, String dataPath) =>
    makeItp(schemaPath, File(dataPath).readAsBytesSync()).parse();

Node child(Node n, String fid) {
  for (final c in n.children) {
    if (c.id == fid) return c;
  }
  throw StateError('$fid not in [${n.children.map((c) => c.id)}]');
}

void main() {
  test('demo_custom:contents/enum/repeat-expr(C 除法)', () {
    final r = parseFile('$smp/demo_custom.ksy', '$smp/demo_custom.bin');
    expect(r.error, isNull, reason: r.error);
    final root = r.root;
    expect(child(root, 'magic').value, [0xab, 0xcd]);
    expect(child(root, 'version').value, 1);
    expect(child(root, 'msg_type').enumLabel, 'data');
    expect(child(root, 'seq_num').value, 42);
    final rd = child(root, 'readings');
    expect(rd.children.length, 2, reason: 'readings 元素数');
    expect(rd.children[0].children[1].value, 25.5);
    expect(rd.children[1].children[1].value, -13.25);
  });

  test('pcap(raw):动态端序 switch + 枚举 case + repeat eos', () {
    final r = parseFile('$fmt/network/pcap.ksy', '$smp/sample_raw.pcap');
    expect(r.error, isNull, reason: r.error);
    final root = r.root;
    expect(child(root, 'magic_number').enumLabel, 'le_microseconds');
    final hdr = child(root, 'hdr');
    expect(child(hdr, 'version_major').value, 2);
    expect(child(hdr, 'network').enumLabel, 'raw');
    final pkts = child(root, 'packets');
    expect(pkts.children.length, 1);
    final pk = pkts.children[0];
    expect(child(pk, 'incl_len').value, 44);
    final body = child(pk, 'body');
    expect(body.kind, NodeKind.bytes);
    expect(body.size(), 44);
  });

  test('pcap(eth):import 链 ethernet_frame -> ipv4 -> protocol_body(参数)', () {
    final r = parseFile('$fmt/network/pcap.ksy', '$smp/sample_eth.pcap');
    expect(r.error, isNull, reason: r.error);
    final pk = child(r.root, 'packets').children[0];
    final body = child(pk, 'body');
    expect(body.typeLabel, 'ethernet_frame');
    expect(body.kind, NodeKind.struct);
    final cands = body.children.where((c) => c.size() == 44).toList();
    expect(cands, isNotEmpty, reason: '44 字节 IP 载荷');
  });

  test('udp_datagram 独立解析', () {
    final seg = File('$smp/sample_raw.pcap').readAsBytesSync().sublist(60);
    final r = makeItp('$fmt/network/udp_datagram.ksy', seg).parse();
    expect(r.error, isNull, reason: r.error);
    final root = r.root;
    expect(child(root, 'src_port').value, 8888);
    expect(child(root, 'dst_port').value, 9999);
    expect(child(root, 'length').value, 24);
    expect(child(root, 'body').size(), 16);
  });

  test('截断数据:报错但保留部分树', () {
    final raw = File('$smp/demo_custom.bin').readAsBytesSync().sublist(0, 6);
    final r = parseFile('$smp/demo_custom.ksy', '$smp/demo_custom.bin');
    final rootTrunc =
        makeItp('$smp/demo_custom.ksy', raw).parse();
    expect(r.error, isNull);
    expect(rootTrunc.error, isNotNull);
    expect(child(rootTrunc.root, 'magic'), isNotNull);
  });

  test('node toJson 导出', () {
    final r = parseFile('$smp/demo_custom.ksy', '$smp/demo_custom.bin');
    final d = child(r.root, 'readings').toJson();
    expect(d['value'], '[2 items]');
    expect((d['children'] as List).length, 2);
  });

  test('惰性数组:repeat-eos 分块加载', () {
    final data = Uint8List.fromList(List.generate(30, (i) => i));
    final schema = loadKsy('meta:\n'
        '  id: t\n'
        '  endian: le\n'
        'seq:\n'
        '  - id: recs\n'
        '    type: rec\n'
        '    repeat: eos\n'
        'types:\n'
        '  rec:\n'
        '    seq:\n'
        '      - id: v\n'
        '        type: u1');
    final itp = Interpreter(schema, data, lazyChunk: 5);
    final r = itp.parse();
    expect(r.error, isNull, reason: r.error);
    final recs = child(r.root, 'recs');
    expect(recs.isLazy, true);
    expect(recs.children.length, 5, reason: '首批 5 个');
    expect(recs.arrayExhausted, false);
    final n1 = itp.loadMoreArrayElements(recs, 10);
    expect(n1, 10);
    expect(recs.children.length, 15);
    expect(recs.children[14].children[0].value, 14, reason: '深度索引元素值');
    itp.loadMoreArrayElements(recs, 100);
    expect(recs.children.length, 30, reason: '全部加载完');
    expect(recs.arrayExhausted, true);
  });

  test('惰性数组:repeat-expr 超阈值才惰性', () {
    // demo_custom readings 计数 2,默认阈值 20 → 急切
    final r1 = parseFile('$smp/demo_custom.ksy', '$smp/demo_custom.bin');
    expect(child(r1.root, 'readings').isLazy, false);
    // 阈值 1 → 惰性,首批 1 个,续载到 2 个
    final data = File('$smp/demo_custom.bin').readAsBytesSync();
    final schema = loadKsy(File('$smp/demo_custom.ksy').readAsStringSync());
    final itp = Interpreter(schema, data, lazyChunk: 1);
    final r2 = itp.parse();
    final rd = child(r2.root, 'readings');
    expect(rd.isLazy, true);
    expect(rd.children.length, 1);
    itp.loadMoreArrayElements(rd, 10);
    expect(rd.children.length, 2);
    expect(rd.arrayExhausted, true, reason: '计数型加载完即 exhausted');
  });
}
