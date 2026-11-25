/// kaitai 表达式:词法分析 + 递归下降解析 + 受限求值。
/// 与 Python 版对照的差异:C 风格除法(向零截断)、`scope::label` 枚举字面量
/// 作为一等语法节点、成员访问 `.` 原生支持。
library;

import 'ksy_engine.dart';
import 'node.dart';

class EvalError implements Exception {
  final String msg;
  EvalError(this.msg);
  @override
  String toString() => msg;
}

// ---------------------------------------------------------------------------
// 词法
// ---------------------------------------------------------------------------

enum TokType { number, string, ident, enumLit, op, eof }

class Tok {
  final TokType type;
  final String text;
  final int pos;
  final dynamic value; // number: int/double; string: String
  Tok(this.type, this.text, this.pos, [this.value]);
  @override
  String toString() => 'Tok($type,$text)';
}

class _Scanner {
  final String src;
  int i = 0;
  _Scanner(this.src);

  String? _peek([int n = 0]) {
    final idx = i + n;
    return idx < src.length ? src[idx] : null;
  }

  Tok next() {
    // 跳过空白
    while (i < src.length && _isSpace(src[i])) {
      i++;
    }
    if (i >= src.length) return Tok(TokType.eof, '', i);
    final start = i;
    final c = src[i];

    // 数字:0x… / 十进制(含小数与指数)
    if (_isDigit(c) || (c == '.' && _peek(1) != null && _isDigit(src[i + 1]))) {
      if (c == '0' && (_peek(1) == 'x' || _peek(1) == 'X')) {
        i += 2;
        while (i < src.length && _isHex(src[i])) {
          i++;
        }
        final t = src.substring(start, i);
        // 注意:int.parse 不接受带 0x 前缀 + radix 16 的组合
        final v = int.tryParse(t.substring(2), radix: 16);
        if (v == null) throw EvalError('非法十六进制字面量 `$t`');
        return Tok(TokType.number, t, start, v);
      }
      var isFloat = false;
      while (i < src.length) {
        final ch = src[i];
        if (_isDigit(ch)) {
          i++;
        } else if (ch == '.' && !isFloat) {
          isFloat = true;
          i++;
        } else if ((ch == 'e' || ch == 'E') &&
            i + 1 < src.length &&
            (_isDigit(src[i + 1]) ||
                ((src[i + 1] == '+' || src[i + 1] == '-') &&
                    i + 2 < src.length &&
                    _isDigit(src[i + 2])))) {
          isFloat = true;
          i += 2;
        } else {
          break;
        }
      }
      final t = src.substring(start, i);
      return Tok(TokType.number, t, start,
          isFloat ? double.parse(t) : int.parse(t));
    }

    // 字符串
    if (c == '"' || c == "'") {
      final quote = c;
      i++;
      final sb = StringBuffer();
      while (i < src.length && src[i] != quote) {
        if (src[i] == '\\' && i + 1 < src.length) {
          i++;
          final e = src[i];
          sb.write(e == 'n' ? '\n' : (e == 't' ? '\t' : e));
        } else {
          sb.write(src[i]);
        }
        i++;
      }
      if (i >= src.length) {
        throw EvalError('字符串未闭合 @pos $start');
      }
      i++; // 闭合引号
      final t = src.substring(start, i);
      return Tok(TokType.string, t, start, sb.toString());
    }

    // 标识符与枚举字面量 scope::label
    if (_isIdentStart(c)) {
      while (i < src.length && _isIdentChar(src[i])) {
        i++;
      }
      var name = src.substring(start, i);
      if (_peek() == ':' && _peek(1) == ':') {
        i += 2;
        if (i < src.length && _isIdentStart(src[i])) {
          final lstart = i;
          while (i < src.length && _isIdentChar(src[i])) {
            i++;
          }
          final label = src.substring(lstart, i);
          return Tok(TokType.enumLit, '$name::$label', start,
              EnumLitRef(name, label));
        }
        throw EvalError('枚举字面量缺少 label @pos $start');
      }
      return Tok(TokType.ident, name, start);
    }

    // 运算符(双字符优先)
    final two = i + 1 < src.length ? src.substring(i, i + 2) : '';
    const twoOps = {
      '<<', '>>', '<=', '>=', '==', '!=', '&&', '||',
    };
    if (twoOps.contains(two)) {
      i += 2;
      return Tok(TokType.op, two, start);
    }
    const oneOps = '+-*/%()[]<>!~&|^?:.,';
    if (oneOps.contains(c)) {
      i++;
      return Tok(TokType.op, c, start);
    }
    throw EvalError('无法识别的字符 `$c` @pos $i');
  }

  static bool _isSpace(String c) =>
      c == ' ' || c == '\t' || c == '\n' || c == '\r';
  static bool _isDigit(String c) => c.codeUnitAt(0) >= 0x30 &&
      c.codeUnitAt(0) <= 0x39;
  static bool _isHex(String c) =>
      _isDigit(c) ||
      (c.toUpperCase().codeUnitAt(0) >= 0x41 &&
          c.toUpperCase().codeUnitAt(0) <= 0x46);
  static bool _isIdentStart(String c) =>
      c == '_' || (c.toLowerCase().codeUnitAt(0) >= 0x61 &&
          c.toLowerCase().codeUnitAt(0) <= 0x7a);
  static bool _isIdentChar(String c) => _isIdentStart(c) || _isDigit(c);
}

class EnumLitRef {
  final String scope;
  final String label;
  EnumLitRef(this.scope, this.label);
}

// ---------------------------------------------------------------------------
// AST
// ---------------------------------------------------------------------------

abstract class Expr {}

class NumLit extends Expr {
  final dynamic value; // int 或 double
  NumLit(this.value);
}

class StrLit extends Expr {
  final String value;
  StrLit(this.value);
}

class IdentExpr extends Expr {
  final String name;
  IdentExpr(this.name);
}

class EnumLitExpr extends Expr {
  final String scope;
  final String label;
  EnumLitExpr(this.scope, this.label);
}

class UnaryExpr extends Expr {
  final String op;
  final Expr operand;
  UnaryExpr(this.op, this.operand);
}

class BinaryExpr extends Expr {
  final String op;
  final Expr left, right;
  BinaryExpr(this.op, this.left, this.right);
}

class CondExpr extends Expr {
  final Expr cond, ifTrue, ifFalse;
  CondExpr(this.cond, this.ifTrue, this.ifFalse);
}

class MemberExpr extends Expr {
  final Expr target;
  final String name;
  MemberExpr(this.target, this.name);
}

class CallExpr extends Expr {
  final String fn;
  final List<Expr> args;
  CallExpr(this.fn, this.args);
}

// ---------------------------------------------------------------------------
// 解析器(优先级爬升)
// ---------------------------------------------------------------------------

class ExprParser {
  final List<Tok> _toks;
  int _p = 0;
  ExprParser(String src) : _toks = _tokenize(src);

  static List<Tok> _tokenize(String src) {
    final s = _Scanner(src);
    final out = <Tok>[];
    while (true) {
      final t = s.next();
      out.add(t);
      if (t.type == TokType.eof) break;
    }
    return out;
  }

  Tok _cur() => _toks[_p];
  bool _atOp(List<String> ops) =>
      _cur().type == TokType.op && ops.contains(_cur().text);
  Tok _eat() => _toks[_p++];

  bool _take(String op) {
    if (_atOp([op])) {
      _p++;
      return true;
    }
    return false;
  }

  Expr parse() {
    final e = _ternary();
    if (_cur().type != TokType.eof) {
      throw EvalError('表达式存在多余部分: `${_cur().text}`');
    }
    return e;
  }

  Expr _ternary() {
    final cond = _or();
    if (_take('?')) {
      final a = _ternary();
      if (!_take(':')) throw EvalError('三元表达式缺少 `:`');
      final b = _ternary();
      return CondExpr(cond, a, b);
    }
    return cond;
  }

  Expr _or() {
    var e = _and();
    while (_take('||')) {
      e = BinaryExpr('||', e, _and());
    }
    return e;
  }

  Expr _and() {
    var e = _bitor();
    while (_take('&&')) {
      e = BinaryExpr('&&', e, _bitor());
    }
    return e;
  }

  Expr _bitor() {
    var e = _bitxor();
    while (_take('|')) {
      e = BinaryExpr('|', e, _bitxor());
    }
    return e;
  }

  Expr _bitxor() {
    var e = _bitand();
    while (_take('^')) {
      e = BinaryExpr('^', e, _bitand());
    }
    return e;
  }

  Expr _bitand() {
    var e = _equality();
    while (_take('&')) {
      e = BinaryExpr('&', e, _equality());
    }
    return e;
  }

  Expr _equality() {
    var e = _relational();
    while (_atOp(const ['==', '!='])) {
      final op = _eat().text;
      e = BinaryExpr(op, e, _relational());
    }
    return e;
  }

  Expr _relational() {
    var e = _shift();
    while (_atOp(const ['<', '<=', '>', '>='])) {
      final op = _eat().text;
      e = BinaryExpr(op, e, _shift());
    }
    return e;
  }

  Expr _shift() {
    var e = _additive();
    while (_atOp(const ['<<', '>>'])) {
      final op = _eat().text;
      e = BinaryExpr(op, e, _additive());
    }
    return e;
  }

  Expr _additive() {
    var e = _mul();
    while (_atOp(const ['+', '-'])) {
      final op = _eat().text;
      e = BinaryExpr(op, e, _mul());
    }
    return e;
  }

  Expr _mul() {
    var e = _unary();
    while (_atOp(const ['*', '/', '%'])) {
      final op = _eat().text;
      e = BinaryExpr(op, e, _unary());
    }
    return e;
  }

  Expr _unary() {
    if (_atOp(const ['-', '+', '!', '~'])) {
      final op = _eat().text;
      return UnaryExpr(op, _unary());
    }
    return _postfix();
  }

  Expr _postfix() {
    var e = _primary();
    while (_take('.')) {
      if (_cur().type != TokType.ident) {
        throw EvalError('`.` 后应为字段名');
      }
      e = MemberExpr(e, _eat().text);
    }
    return e;
  }

  Expr _primary() {
    final t = _cur();
    if (t.type == TokType.number) {
      _p++;
      return NumLit(t.value);
    }
    if (t.type == TokType.string) {
      _p++;
      return StrLit(t.value!);
    }
    if (t.type == TokType.enumLit) {
      _p++;
      return EnumLitExpr(t.value!.scope, t.value!.label);
    }
    if (t.type == TokType.ident) {
      _p++;
      // 内建函数调用
      if (_atOp(const ['(']) &&
          const {'len', 'str', 'int', 'float', 'min', 'max', 'abs', 'round'}
              .contains(t.text)) {
        _p++; // (
        final args = <Expr>[];
        if (!_atOp(const [')'])) {
          args.add(_ternary());
          while (_take(',')) {
            args.add(_ternary());
          }
        }
        if (!_take(')')) throw EvalError('函数调用缺少 `)`');
        return CallExpr(t.text, args);
      }
      return IdentExpr(t.text);
    }
    if (_take('(')) {
      final e = _ternary();
      if (!_take(')')) throw EvalError('缺少 `)`');
      return e;
    }
    throw EvalError('意外的记号 `${t.text}`');
  }
}

// ---------------------------------------------------------------------------
// 求值
// ---------------------------------------------------------------------------

/// 结构体实例在表达式中的视图(支持字段访问与 `_root`/`_parent` 链)。
class NodeScope {
  final Interpreter itp;
  final Node node;
  NodeScope(this.itp, this.node);

  dynamic field(String name) {
    for (final c in node.children) {
      if (c.id == name) return itp.scopeValue(c);
    }
    // value 实例按需求值
    final td = node.typedef;
    if (td != null) {
      final insts = td['instances'];
      if (insts is Map && insts[name] is Map) {
        final spec = insts[name] as Map;
        if (spec['value'] != null) {
          return itp.evalSchemaExpr(spec['value'], this, node.tdModule);
        }
      }
    }
    final p = node.parentRef;
    if (p != null) return NodeScope(itp, p).field(name);
    throw EvalError('未知字段 `$name`');
  }
}

dynamic evalExpr(Expr e, Env env) {
  if (e is NumLit) return e.value;
  if (e is StrLit) return e.value;
  if (e is EnumLitExpr) return env.itp.enumLiteralInt(e.scope, e.label, env.moduleId);
  if (e is IdentExpr) return env.lookup(e.name);
  if (e is MemberExpr) {
    final t = evalExpr(e.target, env);
    if (t is NodeScope) return t.field(e.name);
    throw EvalError('对非结构体值取字段 `.${e.name}`');
  }
  if (e is UnaryExpr) {
    final v = evalExpr(e.operand, env);
    switch (e.op) {
      case '-':
        return -_asNum(v, e.op);
      case '+':
        return _asNum(v, e.op);
      case '!':
        return !_truthy(v);
      case '~':
        return ~_asInt(v);
    }
  }
  if (e is CondExpr) {
    return _truthy(evalExpr(e.cond, env))
        ? evalExpr(e.ifTrue, env)
        : evalExpr(e.ifFalse, env);
  }
  if (e is CallExpr) {
    final args = e.args.map((a) => evalExpr(a, env)).toList();
    return _call(e.fn, args);
  }
  if (e is BinaryExpr) {
    final l = evalExpr(e.left, env);
    final r = evalExpr(e.right, env);
    return _binary(e.op, l, r);
  }
  throw EvalError('未知表达式节点 ${e.runtimeType}');
}

bool _truthy(dynamic v) {
  if (v is bool) return v;
  if (v is num) return v != 0;
  if (v == null) return false;
  return true;
}

num _asNum(dynamic v, String op) {
  if (v is num) return v;
  if (v is bool) return v ? 1 : 0;
  throw EvalError('一元 `$op` 作用于非数值: $v');
}

int _asInt(dynamic v) {
  if (v is int) return v;
  if (v is double) return v.truncate();
  throw EvalError('期待整数,得到 $v');
}

dynamic _call(String fn, List<dynamic> args) {
  switch (fn) {
    case 'len':
      final a = args[0];
      if (a is List) return a.length;
      if (a is String) return a.length;
      throw EvalError('len() 仅支持数组/字符串');
    case 'str':
      return args[0].toString();
    case 'int':
      return _asInt(args[0]);
    case 'float':
      final a = args[0];
      if (a is num) return a.toDouble();
      if (a is String) return double.parse(a);
      throw EvalError('float() 转换失败');
    case 'min':
      return args.reduce((a, b) => _compare(a, b) < 0 ? a : b);
    case 'max':
      return args.reduce((a, b) => _compare(a, b) > 0 ? a : b);
    case 'abs':
      return _asNum(args[0], 'abs').abs();
    case 'round':
      return _asNum(args[0], 'round').round();
  }
  throw EvalError('未知函数 $fn');
}

int _compare(dynamic a, dynamic b) {
  if (a is num && b is num) return a.compareTo(b);
  if (a is String && b is String) return a.compareTo(b);
  throw EvalError('min/max 比较类型不匹配');
}

dynamic _binary(String op, dynamic l, dynamic r) {
  switch (op) {
    case '==':
      return _eq(l, r);
    case '!=':
      return !_eq(l, r);
    case '<':
    case '<=':
    case '>':
    case '>=':
      final c = _compare(l, r);
      switch (op) {
        case '<':
          return c < 0;
        case '<=':
          return c <= 0;
        case '>':
          return c > 0;
        case '>=':
          return c >= 0;
      }
    case '+':
      if (l is String || r is String) return '${_disp(l)}${_disp(r)}';
      return _arith(op, l, r);
    case '-':
    case '*':
    case '/':
    case '%':
      return _arith(op, l, r);
    case '<<':
      return _asInt(l) << _asInt(r);
    case '>>':
      return _asInt(l) >> _asInt(r);
    case '&':
      return _asInt(l) & _asInt(r);
    case '|':
      return _asInt(l) | _asInt(r);
    case '^':
      return _asInt(l) ^ _asInt(r);
    case '&&':
      return _truthy(l) && _truthy(r);
    case '||':
      return _truthy(l) || _truthy(r);
  }
  throw EvalError('未知运算符 `$op`');
}

bool _eq(dynamic l, dynamic r) {
  if (l is num && r is num) return l == r;
  if (l is String && r is String) return l == r;
  if (l == null || r == null) return l == r;
  return l.toString() == r.toString();
}

String _disp(dynamic v) => v is String ? v : v.toString();

dynamic _arith(String op, dynamic l, dynamic r) {
  final ln = _asNum(l, op), rn = _asNum(r, op);
  final bothInt = l is int && r is int;
  switch (op) {
    case '+':
      return ln + rn;
    case '-':
      return ln - rn;
    case '*':
      return ln * rn;
    case '/':
      if (bothInt) {
        if (rn == 0) throw EvalError('除零');
        return (ln / rn).truncate(); // C 语义:向零截断
      }
      if (rn == 0) throw EvalError('除零');
      return ln / rn;
    case '%':
      if (bothInt) {
        if (rn == 0) throw EvalError('模零');
        return ln.remainder(rn);
      }
      return ln % rn;
  }
  throw EvalError('未知算术运算符 `$op`');
}
