package com.smartdock.assistant.engine.core.optionmap;

import java.util.ArrayList;
import java.util.List;

/**
 * 补丁表达式的词法器：把原文切成 token，不认的字符直接拒绝（白名单即文法本身）。
 *
 * <p>只支持 ZCode optionSpecs.reasoningLevel.map 里实际出现的写法：字符串、数字、
 * true/false、变量 {@code reasoningLevel}、对象/数组、{@code == != ! && || ? :}
 * 与圆括号。函数调用、成员访问、算术、循环一律"词法上就不存在"，不是靠黑名单拦。</p>
 */
final class OptionMapLexer {

    enum Kind { STRING, NUMBER, IDENT, TRUE, FALSE, LBRACE, RBRACE, LBRACKET, RBRACKET,
        COLON, COMMA, QUESTION, EQ, NE, AND, OR, NOT, LPAREN, RPAREN, EOF }

    record Token(Kind kind, String text, int offset) {
    }

    private final String src;
    private int pos;

    private OptionMapLexer(String src) {
        this.src = src;
        this.pos = 0;
    }

    static List<Token> tokenize(String src) {
        return new OptionMapLexer(src).run();
    }

    private List<Token> run() {
        List<Token> out = new ArrayList<>();
        while (true) {
            skipSpace();
            if (pos >= src.length()) {
                out.add(new Token(Kind.EOF, "", pos));
                return out;
            }
            int start = pos;
            char c = src.charAt(pos);
            switch (c) {
                case '{' -> { pos++; out.add(new Token(Kind.LBRACE, "{", start)); }
                case '}' -> { pos++; out.add(new Token(Kind.RBRACE, "}", start)); }
                case '[' -> { pos++; out.add(new Token(Kind.LBRACKET, "[", start)); }
                case ']' -> { pos++; out.add(new Token(Kind.RBRACKET, "]", start)); }
                case '(' -> { pos++; out.add(new Token(Kind.LPAREN, "(", start)); }
                case ')' -> { pos++; out.add(new Token(Kind.RPAREN, ")", start)); }
                case ':' -> { pos++; out.add(new Token(Kind.COLON, ":", start)); }
                case ',' -> { pos++; out.add(new Token(Kind.COMMA, ",", start)); }
                case '?' -> { pos++; out.add(new Token(Kind.QUESTION, "?", start)); }
                case '"', '\'' -> out.add(readString(c));
                default -> {
                    if (c == '=' && pos + 1 < src.length() && src.charAt(pos + 1) == '=') {
                        pos += 2;
                        out.add(new Token(Kind.EQ, "==", start));
                    } else if (c == '!' && pos + 1 < src.length() && src.charAt(pos + 1) == '=') {
                        pos += 2;
                        out.add(new Token(Kind.NE, "!=", start));
                    } else if (c == '!') {
                        pos++;
                        out.add(new Token(Kind.NOT, "!", start));
                    } else if (c == '&' && pos + 1 < src.length() && src.charAt(pos + 1) == '&') {
                        pos += 2;
                        out.add(new Token(Kind.AND, "&&", start));
                    } else if (c == '|' && pos + 1 < src.length() && src.charAt(pos + 1) == '|') {
                        pos += 2;
                        out.add(new Token(Kind.OR, "||", start));
                    } else if (Character.isDigit(c) || (c == '-' && pos + 1 < src.length()
                        && Character.isDigit(src.charAt(pos + 1)))) {
                        out.add(readNumber());
                    } else if (Character.isLetter(c) || c == '_') {
                        out.add(readIdent());
                    } else {
                        throw new OptionMapException("不认识的字符 '" + c + "'（表达式只允许档位变量、字符串、"
                            + "对象/数组与比较/逻辑/三元运算）", start);
                    }
                }
            }
        }
    }

    private void skipSpace() {
        while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) {
            pos++;
        }
    }

    private Token readString(char quote) {
        int start = pos;
        pos++;
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos++);
            if (c == quote) {
                return new Token(Kind.STRING, sb.toString(), start);
            }
            if (c == '\\') {
                if (pos >= src.length()) {
                    break;
                }
                char e = src.charAt(pos++);
                switch (e) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case '"' -> sb.append('"');
                    case '\'' -> sb.append('\'');
                    case '\\' -> sb.append('\\');
                    default -> throw new OptionMapException("字符串里不认识的转义 \\" + e, pos - 2);
                }
            } else {
                sb.append(c);
            }
        }
        throw new OptionMapException("字符串没有闭合", start);
    }

    private Token readNumber() {
        int start = pos;
        if (src.charAt(pos) == '-') {
            pos++;
        }
        while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
            pos++;
        }
        if (pos < src.length() && src.charAt(pos) == '.') {
            pos++;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
                pos++;
            }
        }
        return new Token(Kind.NUMBER, src.substring(start, pos), start);
    }

    private Token readIdent() {
        int start = pos;
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (Character.isLetterOrDigit(c) || c == '_') {
                pos++;
            } else {
                break;
            }
        }
        String word = src.substring(start, pos);
        return switch (word) {
            case "true" -> new Token(Kind.TRUE, word, start);
            case "false" -> new Token(Kind.FALSE, word, start);
            default -> new Token(Kind.IDENT, word, start);
        };
    }
}
