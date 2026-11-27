/// kaitai 表达式:词法分析 + 递归下降解析 + 受限求值。
/// C 语义整数除法(向零截断)、`scope::label` 枚举字面量、成员访问。
package com.kaitai.ide.engine

class EvalError(msg: String) : Exception(msg)

enum class TokType { NUMBER, STRING, IDENT, ENUM_LIT, OP, EOF }

class Tok(val type: TokType, val text: String, val pos: Int, val value: Any? = null)

class EnumLitRef(val scope: String, val label: String)

private class Scanner(val src: String) {
    var i = 0
    fun peek(n: Int = 0): Char? = (i + n).takeIf { it < src.length }?.let { src[it] }
    fun next(): Tok {
        while (i < src.length && src[i].isWhitespace()) i++
        if (i >= src.length) return Tok(TokType.EOF, "", i)
        val start = i
        val c = src[i]
        // 数字
        if (c.isDigit() || (c == '.' && (peek(1)?.isDigit() == true))) {
            if (c == '0' && (peek(1) == 'x' || peek(1) == 'X')) {
                i += 2
                while (i < src.length && src[i].isHex()) i++
                val t = src.substring(start, i)
                val v = t.substring(2).toLongOrNull(16)
                    ?: throw EvalError("非法十六进制字面量 `$t`")
                return Tok(TokType.NUMBER, t, start, v)
            }
            var isFloat = false
            while (i < src.length) {
                val ch = src[i]
                if (ch.isDigit()) i++
                else if (ch == '.' && !isFloat) { isFloat = true; i++ }
                else if ((ch == 'e' || ch == 'E') && i + 1 < src.length &&
                    (src[i + 1].isDigit() || ((src[i + 1] == '+' || src[i + 1] == '-') && i + 2 < src.length && src[i + 2].isDigit()))) {
                    isFloat = true; i += 2
                } else break
            }
            val t = src.substring(start, i)
            return Tok(TokType.NUMBER, t, start, if (isFloat) t.toDouble() else t.toLong())
        }
        // 字符串
        if (c == '"' || c == '\'') {
            val quote = c; i++
            val sb = StringBuilder()
            while (i < src.length && src[i] != quote) {
                if (src[i] == '\\' && i + 1 < src.length) {
                    i++
                    sb.append(when (src[i]) { 'n' -> '\n'; 't' -> '\t'; else -> src[i] })
                } else sb.append(src[i])
                i++
            }
            if (i >= src.length) throw EvalError("字符串未闭合 @pos $start")
            i++
            return Tok(TokType.STRING, src.substring(start, i), start, sb.toString())
        }
        // 标识符与枚举字面量
        if (c.isIdentStart()) {
            while (i < src.length && src[i].isIdentChar()) i++
            val name = src.substring(start, i)
            if (peek() == ':' && peek(1) == ':') {
                i += 2
                if (i < src.length && src[i].isIdentStart()) {
                    val ls = i
                    while (i < src.length && src[i].isIdentChar()) i++
                    return Tok(TokType.ENUM_LIT, "$name::${src.substring(ls, i)}", start,
                        EnumLitRef(name, src.substring(ls, i)))
                }
                throw EvalError("枚举字面量缺少 label @pos $start")
            }
            return Tok(TokType.IDENT, name, start)
        }
        // 运算符
        val two = if (i + 1 < src.length) src.substring(i, i + 2) else ""
        if (two in setOf("<<", ">>", "<=", ">=", "==", "!=", "&&", "||")) {
            i += 2
            return Tok(TokType.OP, two, start)
        }
        if (c in "+-*/%()[]<>!~&|^?:.,") {
            i++
            return Tok(TokType.OP, c.toString(), start)
        }
        throw EvalError("无法识别的字符 `$c` @pos $i")
    }
    companion object {
        fun Char.isHex(): Boolean = isDigit() || (uppercaseChar() in 'A'..'F')
        fun Char.isIdentStart(): Boolean = this == '_' || lowercaseChar() in 'a'..'z'
        fun Char.isIdentChar(): Boolean = isIdentStart() || isDigit()
    }
}

sealed class Expr
data class NumLit(val value: Any) : Expr()
data class StrLit(val value: String) : Expr()
data class IdentExpr(val name: String) : Expr()
data class EnumLitExpr(val scope: String, val label: String) : Expr()
data class UnaryExpr(val op: String, val e: Expr) : Expr()
data class BinaryExpr(val op: String, val l: Expr, val r: Expr) : Expr()
data class CondExpr(val c: Expr, val a: Expr, val b: Expr) : Expr()
data class MemberExpr(val target: Expr, val name: String) : Expr()
data class CallExpr(val fn: String, val args: List<Expr>) : Expr()

class ExprParser(src: String) {
    private val toks = tokenize(src)
    private var p = 0
    companion object {
        private fun tokenize(src: String): List<Tok> {
            val sc = Scanner(src)
            val out = mutableListOf<Tok>()
            while (true) {
                val t = sc.next(); out.add(t); if (t.type == TokType.EOF) break
            }
            return out
        }
        private val builtins = setOf("len", "str", "int", "float", "min", "max", "abs", "round")
    }

    private fun cur() = toks[p]
    private fun atOp(vararg ops: String) = cur().type == TokType.OP && cur().text in ops
    private fun eat() = toks[p++]
    private fun take(op: String): Boolean { if (atOp(op)) { p++; return true }; return false }

    fun parse(): Expr {
        val e = ternary()
        if (cur().type != TokType.EOF) throw EvalError("表达式存在多余部分: `${cur().text}`")
        return e
    }

    private fun ternary(): Expr {
        val cond = orE()
        if (take("?")) {
            val a = ternary()
            if (!take(":")) throw EvalError("三元表达式缺少 `:`")
            val b = ternary()
            return CondExpr(cond, a, b)
        }
        return cond
    }
    private fun orE(): Expr { var e = andE(); while (take("||")) e = BinaryExpr("||", e, andE()); return e }
    private fun andE(): Expr { var e = bitor(); while (take("&&")) e = BinaryExpr("&&", e, bitor()); return e }
    private fun bitor(): Expr { var e = bitxor(); while (take("|")) e = BinaryExpr("|", e, bitxor()); return e }
    private fun bitxor(): Expr { var e = bitand(); while (take("^")) e = BinaryExpr("^", e, bitand()); return e }
    private fun bitand(): Expr { var e = eq(); while (take("&")) e = BinaryExpr("&", e, eq()); return e }
    private fun eq(): Expr { var e = rel(); while (atOp("==", "!=")) { val op = eat().text; e = BinaryExpr(op, e, rel()) }; return e }
    private fun rel(): Expr { var e = shift(); while (atOp("<", "<=", ">", ">=")) { val op = eat().text; e = BinaryExpr(op, e, shift()) }; return e }
    private fun shift(): Expr { var e = add(); while (atOp("<<", ">>")) { val op = eat().text; e = BinaryExpr(op, e, add()) }; return e }
    private fun add(): Expr { var e = mul(); while (atOp("+", "-")) { val op = eat().text; e = BinaryExpr(op, e, mul()) }; return e }
    private fun mul(): Expr { var e = un(); while (atOp("*", "/", "%")) { val op = eat().text; e = BinaryExpr(op, e, un()) }; return e }
    private fun un(): Expr =
        if (atOp("-", "+", "!", "~")) UnaryExpr(eat().text, un()) else postfix()
    private fun postfix(): Expr {
        var e = primary()
        while (take(".")) {
            if (cur().type != TokType.IDENT) throw EvalError("`.` 后应为字段名")
            e = MemberExpr(e, eat().text)
        }
        return e
    }
    private fun primary(): Expr {
        val t = cur()
        when (t.type) {
            TokType.NUMBER -> { p++; return NumLit(t.value!!) }
            TokType.STRING -> { p++; return StrLit(t.value as String) }
            TokType.ENUM_LIT -> { p++; val r = t.value as EnumLitRef; return EnumLitExpr(r.scope, r.label) }
            TokType.IDENT -> {
                p++
                if (atOp("(") && t.text in builtins) {
                    p++
                    val args = mutableListOf<Expr>()
                    if (!atOp(")")) { args.add(ternary()); while (take(",")) args.add(ternary()) }
                    if (!take(")")) throw EvalError("函数调用缺少 `)`")
                    return CallExpr(t.text, args)
                }
                return IdentExpr(t.text)
            }
            else -> {}
        }
        if (take("(")) {
            val e = ternary()
            if (!take(")")) throw EvalError("缺少 `)`")
            return e
        }
        throw EvalError("意外的记号 `${t.text}`")
    }
}

// ---------------------------------------------------------------------------
// 求值
// ---------------------------------------------------------------------------

class NodeScope(val itp: Interpreter, val node: Node) {
    fun field(name: String): Any? {
        for (c in node.children) if (c.id == name) return itp.scopeValue(c)
        val td = node.typedef
        if (td != null) {
            val insts = td["instances"]
            if (insts is Map<*, *>) {
                val spec = insts[name]
                if (spec is Map<*, *> && spec["value"] != null) {
                    return itp.evalSchemaExpr(spec["value"]!!, NodeScope(itp, node), node.tdModule)
                }
            }
        }
        val p = node.parentRef ?: throw EvalError("未知字段 `$name`")
        return NodeScope(itp, p).field(name)
    }
}

class Env(
    val itp: Interpreter,
    val node: Node,
    private val lastItem: Any? = null,
    val moduleId: String? = null,
) {
    fun lookup(name: String): Any? = when (name) {
        "_" -> lastItem ?: throw EvalError("`_` 仅在 repeat-until 中可用")
        "_root" -> itp.rootNode?.let { NodeScope(itp, it) }
        "_parent" -> node.parentRef?.let { NodeScope(itp, it) }
        else -> {
            val pv = node.params
            if (pv != null && pv.containsKey(name)) pv[name]
            else NodeScope(itp, node).field(name)
        }
    }
}

fun evalExpr(e: Expr, env: Env): Any? = when (e) {
    is NumLit -> e.value
    is StrLit -> e.value
    is EnumLitExpr -> env.itp.enumLiteralInt(e.scope, e.label, env.moduleId)
    is IdentExpr -> env.lookup(e.name)
    is MemberExpr -> {
        val t = evalExpr(e.target, env)
        if (t is NodeScope) t.field(e.name)
        else throw EvalError("对非结构体值取字段 `.${e.name}`")
    }
    is UnaryExpr -> {
        val v = evalExpr(e.e, env)
        when (e.op) {
            "-" -> negNum(v)
            "+" -> asNum(v)
            "!" -> !truthy(v)
            "~" -> asLong(v).inv()
            else -> throw EvalError("未知一元 ${e.op}")
        }
    }
    is CondExpr -> if (truthy(evalExpr(e.c, env))) evalExpr(e.a, env) else evalExpr(e.b, env)
    is CallExpr -> call(e.fn, e.args.map { evalExpr(it, env) })
    is BinaryExpr -> {
        val l = evalExpr(e.l, env)
        val r = evalExpr(e.r, env)
        binary(e.op, l, r)
    }
}

fun truthy(v: Any?): Boolean = when (v) {
    is Boolean -> v
    is Number -> v.toDouble() != 0.0
    null -> false
    else -> true
}

fun negNum(v: Any?): Number = when (val n = asNum(v)) {
    is Long -> -n
    is Double -> -n
    else -> throw EvalError("一元负号类型错误")
}

private fun asNum(v: Any?): Number = when (v) {
    is Long -> v
    is Int -> v.toLong()
    is Double -> v
    is Boolean -> if (v) 1L else 0L
    else -> throw EvalError("期待数值,得到 $v")
}

private fun asLong(v: Any?): Long = when (v) {
    is Long -> v
    is Int -> v.toLong()
    is Double -> v.toLong()
    else -> throw EvalError("期待整数,得到 $v")
}

private fun call(fn: String, args: List<Any?>): Any? = when (fn) {
    "len" -> when (val a = args[0]) {
        is List<*> -> a.size
        is String -> a.length
        else -> throw EvalError("len() 仅支持数组/字符串")
    }
    "str" -> args[0].toString()
    "int" -> asLong(args[0])
    "float" -> when (val a = args[0]) {
        is Number -> a.toDouble()
        is String -> a.toDouble()
        else -> throw EvalError("float() 转换失败")
    }
    "min" -> args.reduce { a, b -> if (cmpAny(a, b) < 0) a else b }
    "max" -> args.reduce { a, b -> if (cmpAny(a, b) > 0) a else b }
    "abs" -> when (val a = asNum(args[0])) { is Long -> kotlin.math.abs(a); else -> kotlin.math.abs(a.toDouble()) }
    "round" -> kotlin.math.round(asNum(args[0]).toDouble()).toLong()
    else -> throw EvalError("未知函数 $fn")
}

private fun cmpAny(a: Any?, b: Any?): Int = when {
    a is Long && b is Long -> a.compareTo(b)
    a is Number && b is Number -> a.toDouble().compareTo(b.toDouble())
    a is String && b is String -> a.compareTo(b)
    else -> throw EvalError("比较类型不匹配")
}

private fun disp(v: Any?): String = if (v is String) v else v.toString()

private fun eqAny(l: Any?, r: Any?): Boolean = when {
    l is Number && r is Number -> l.toDouble() == r.toDouble()
    l is String && r is String -> l == r
    l == null || r == null -> l == null && r == null
    else -> l.toString() == r.toString()
}

private fun binary(op: String, l: Any?, r: Any?): Any? = when (op) {
    "==" -> eqAny(l, r)
    "!=" -> !eqAny(l, r)
    "<", "<=", ">", ">=" -> {
        val c = cmpAny(l, r)
        when (op) { "<" -> c < 0; "<=" -> c <= 0; ">" -> c > 0; else -> c >= 0 }
    }
    "+" -> if (l is String || r is String) disp(l) + disp(r) else arith(op, l, r)
    "-", "*", "/", "%" -> arith(op, l, r)
    "<<" -> asLong(l) shl asLong(r).toInt()
    ">>" -> asLong(l) shr asLong(r).toInt()
    "&" -> asLong(l) and asLong(r)
    "|" -> asLong(l) or asLong(r)
    "^" -> asLong(l) xor asLong(r)
    "&&" -> truthy(l) && truthy(r)
    "||" -> truthy(l) || truthy(r)
    else -> throw EvalError("未知运算符 `$op`")
}

private fun arith(op: String, l: Any?, r: Any?): Any {
    val bothInt = l is Long && r is Long
    return if (!bothInt) {
        val a = asNum(l).toDouble(); val b = asNum(r).toDouble()
        when (op) {
            "+" -> a + b; "-" -> a - b; "*" -> a * b
            "/" -> { if (b == 0.0) throw EvalError("除零"); a / b }
            "%" -> a % b
            else -> throw EvalError("未知算术 `$op`")
        }
    } else {
        val a = asLong(l); val b = asLong(r)
        when (op) {
            "+" -> a + b; "-" -> a - b; "*" -> a * b
            "/" -> { if (b == 0L) throw EvalError("除零"); a / b } // C 语义:向零截断
            "%" -> { if (b == 0L) throw EvalError("模零"); a % b }
            else -> throw EvalError("未知算术 `$op`")
        }
    }
}
