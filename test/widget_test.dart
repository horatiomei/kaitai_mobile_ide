// 防止 `flutter create` 在 CI 里生成引用默认 MyApp 的模板测试。
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('占位测试(真实回归见 engine_test.dart)', () {
    expect(1 + 1, 2);
  });
}
