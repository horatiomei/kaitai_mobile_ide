/// 解析页:上半解析树、下半 Hex,中间可拖动分割条调比例。
import 'package:flutter/material.dart';

import '../app_state.dart';
import 'hex.dart';
import 'tree.dart';

class ParsePage extends StatefulWidget {
  final AppState state;
  const ParsePage({super.key, required this.state});

  @override
  State<ParsePage> createState() => _ParsePageState();
}

class _ParsePageState extends State<ParsePage> {
  static const double _handleH = 26;

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(builder: (context, constraints) {
      final h = constraints.maxHeight;
      final ratio = widget.state.splitRatio;
      final treeH = (h - _handleH) * ratio;
      return Column(children: [
        SizedBox(height: treeH, child: TreePage(state: widget.state)),
        GestureDetector(
          behavior: HitTestBehavior.opaque,
          onVerticalDragUpdate: (d) {
            final dy = d.primaryDelta ?? 0;
            final r =
                (widget.state.splitRatio + dy / (h - _handleH)).clamp(0.12, 0.88);
            widget.state.setSplitRatio(r);
          },
          child: Container(
            height: _handleH,
            color: const Color(0xFF1e2530),
            child: Row(mainAxisAlignment: MainAxisAlignment.center, children: [
              Container(
                width: 44,
                height: 4,
                margin: const EdgeInsets.symmetric(vertical: 4),
                decoration: BoxDecoration(
                  color: Colors.blueAccent.withValues(alpha: 0.7),
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
              const SizedBox(width: 8),
              Text('拖动调整比例',
                  style: TextStyle(
                      fontSize: 10, color: Colors.grey.shade600)),
            ]),
          ),
        ),
        Expanded(child: HexPage(state: widget.state)),
      ]);
    });
  }
}
