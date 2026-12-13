package com.smartdock.assistant.engine.core.optionmap;

import java.util.ArrayList;
import java.util.List;

/**
 * 递归下降解析器：token 序列 → 语法树。文法见 {@link OptionMap} 的类注释。
 *
 * <p>解析期就把"只有 reasoningLevel 一个变量、对象键必须是字符串字面量"钉死——
 * 不在文法里的写法在装配期（编译一次）就失败，运行时只剩求值。</p>
 */
final class OptionMapParser {

    /** 语法树节点（密封，求值器只需处理这七种形状） */
    sealed interface Node permits Lit, Var, Not, Logic, Compare, Ternary, Obj, Arr {
    }

    record Lit(Object value) implements Node {
    }

    record Var() implements Node {
    }

    record Not(Node inner) implements Node {
    }

    record Logic(boolean and, Node left, Node right) implements Node {
    }

    record Compare(boolean negated, Node left, Node right) implements Node {
    }

    record Ternary(Node cond, Node whenTrue, Node whenFalse) implements Node {
    }

    record Obj(List<String> keys, List<Node> values) implements Node {
    }

    record Arr(List<Node> items) implements Node {
    }

    private final List<OptionMapLexer.Token> tokens;
    private int idx;

    private OptionMapParser(List<OptionMapLexer.Token> tokens) {
        this.tokens = tokens;
        this.idx = 0;
    }

    static Node parse(String src) {
        OptionMapParser p = new OptionMapParser(OptionMapLexer.tokenize(src));
        Node node = p.ternary();
        p.expect(OptionMapLexer.Kind.EOF, "表达式末尾还有多余内容");
        return node;
    }

    private OptionMapLexer.Token peek() {
        return tokens.get(idx);
    }

    private OptionMapLexer.Token next() {
        return tokens.get(idx++);
    }

    private void expect(OptionMapLexer.Kind kind, String message) {
        OptionMapLexer.Token t = peek();
        if (t.kind() != kind) {
            throw new OptionMapException(message + "（看到 '" + (t.text().isEmpty() ? "末尾" : t.text()) + "'）",
                t.offset());
        }
        idx++;
    }

    private Node ternary() {
        Node cond = or();
        if (peek().kind() != OptionMapLexer.Kind.QUESTION) {
            return cond;
        }
        next();
        Node whenTrue = ternary();
        expect(OptionMapLexer.Kind.COLON, "三元表达式缺冒号");
        Node whenFalse = ternary();
        return new Ternary(cond, whenTrue, whenFalse);
    }

    private Node or() {
        Node left = and();
        while (peek().kind() == OptionMapLexer.Kind.OR) {
            next();
            left = new Logic(false, left, and());
        }
        return left;
    }

    private Node and() {
        Node left = equality();
        while (peek().kind() == OptionMapLexer.Kind.AND) {
            next();
            left = new Logic(true, left, equality());
        }
        return left;
    }

    private Node equality() {
        Node left = unary();
        while (peek().kind() == OptionMapLexer.Kind.EQ || peek().kind() == OptionMapLexer.Kind.NE) {
            boolean negated = next().kind() == OptionMapLexer.Kind.NE;
            left = new Compare(negated, left, unary());
        }
        return left;
    }

    private Node unary() {
        if (peek().kind() == OptionMapLexer.Kind.NOT) {
            next();
            return new Not(unary());
        }
        return primary();
    }

    private Node primary() {
        OptionMapLexer.Token t = peek();
        switch (t.kind()) {
            case STRING -> {
                next();
                return new Lit(t.text());
            }
            case NUMBER -> {
                next();
                return new Lit(parseNumber(t));
            }
            case TRUE, FALSE -> {
                next();
                return new Lit(t.kind() == OptionMapLexer.Kind.TRUE);
            }
            case IDENT -> {
                next();
                if (!OptionMap.RESERVED_VAR.equals(t.text())) {
                    throw new OptionMapException("只认变量 " + OptionMap.RESERVED_VAR
                        + "（原生档值），不认识 '" + t.text() + "'", t.offset());
                }
                return new Var();
            }
            case LPAREN -> {
                next();
                Node inner = ternary();
                expect(OptionMapLexer.Kind.RPAREN, "圆括号没有闭合");
                return inner;
            }
            case LBRACE -> {
                return object();
            }
            case LBRACKET -> {
                return array();
            }
            default -> throw new OptionMapException("这里需要一个值（字符串/数字/true/false/"
                + OptionMap.RESERVED_VAR + "/对象/数组）", t.offset());
        }
    }

    private Node object() {
        int start = peek().offset();
        expect(OptionMapLexer.Kind.LBRACE, "对象缺左花括号");
        List<String> keys = new ArrayList<>();
        List<Node> values = new ArrayList<>();
        if (peek().kind() == OptionMapLexer.Kind.RBRACE) {
            next();
            return new Obj(keys, values);
        }
        while (true) {
            OptionMapLexer.Token key = peek();
            if (key.kind() != OptionMapLexer.Kind.STRING) {
                throw new OptionMapException("对象的键必须是双引号字符串", key.offset());
            }
            next();
            if (keys.contains(key.text())) {
                throw new OptionMapException("同一个对象里重复的键 \"" + key.text() + "\"", key.offset());
            }
            keys.add(key.text());
            expect(OptionMapLexer.Kind.COLON, "对象的键后面缺冒号");
            values.add(ternary());
            if (peek().kind() == OptionMapLexer.Kind.COMMA) {
                next();
                continue;
            }
            expect(OptionMapLexer.Kind.RBRACE, "对象缺右花括号");
            break;
        }
        return new Obj(keys, values);
    }

    private Node array() {
        expect(OptionMapLexer.Kind.LBRACKET, "数组缺左方括号");
        List<Node> items = new ArrayList<>();
        if (peek().kind() == OptionMapLexer.Kind.RBRACKET) {
            next();
            return new Arr(items);
        }
        while (true) {
            items.add(ternary());
            if (peek().kind() == OptionMapLexer.Kind.COMMA) {
                next();
                continue;
            }
            expect(OptionMapLexer.Kind.RBRACKET, "数组缺右方括号");
            break;
        }
        return new Arr(items);
    }

    private static Object parseNumber(OptionMapLexer.Token t) {
        String text = t.text();
        if (text.contains(".")) {
            return Double.parseDouble(text);
        }
        return Long.parseLong(text);
    }
}
