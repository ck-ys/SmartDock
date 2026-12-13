package com.smartdock.assistant.engine.core.optionmap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 受限"原生档 → 请求体补丁"表达式（照本地 ZCode 的 optionSpecs.reasoningLevel.map）。
 *
 * <p>唯一变量 {@code reasoningLevel}（该模型当前档位的原生值，如 {@code low}/{@code disabled}），
 * 求值结果必须是一个 JSON 对象；文法只保留 ZCode 实际用到的写法：</p>
 *
 * <pre>
 * expr    := ternary
 * ternary := or ('?' ternary ':' ternary)?
 * or      := and ('||' and)*
 * and     := equality ('&&' equality)*
 * equality:= unary (('=='|'!=') unary)*
 * unary   := '!' unary | primary
 * primary := '字符串' | 数字 | true | false | reasoningLevel | '(' expr ')'
 *          | '{' (字符串 ':' expr (',' 字符串 ':' expr)*)? '}'
 *          | '[' (expr (',' expr)*)? ']'
 * </pre>
 *
 * <p>没有函数调用、成员访问、算术——这些词法上就不存在，白名单即文法本身。
 * 编译结果按表达式原文缓存（同一条规则只解析一次，之后每请求只求值）。</p>
 */
public final class OptionMap {

    /** 唯一合法变量名（与 ZCode 一致） */
    public static final String RESERVED_VAR = "reasoningLevel";

    private static final ConcurrentHashMap<String, OptionMapParser.Node> CACHE = new ConcurrentHashMap<>();

    private OptionMap() {
    }

    /**
     * 编译期校验（保存时 / 能力行加载时）。
     *
     * @throws OptionMapException 词法/语法/非法变量等不合法写法，带字符下标
     */
    public static void validate(String expression) {
        OptionMapParser.Node node = compile(expression);
        // 保存期就把"算出来不是对象"的形状拦掉（如只写 reasoningLevel，或数组）；
        // 三元的两个分支都得是对象（种子里的 disabled ? {...} : {...} 是合法根形状）
        if (!objectShape(node)) {
            throw new OptionMapException("整个表达式的结果必须是一个对象（形如 {\"...\": ...}）", -1);
        }
    }

    /** 静态判定：这条式子的任何求值路径是否都只能产出对象 */
    private static boolean objectShape(OptionMapParser.Node node) {
        if (node instanceof OptionMapParser.Ternary ternary) {
            return objectShape(ternary.whenTrue()) && objectShape(ternary.whenFalse());
        }
        return node instanceof OptionMapParser.Obj;
    }

    /**
     * 求值：把该模型的当前原生档值代入表达式，得到请求体补丁。
     *
     * @param expression     表达式原文（非空）
     * @param reasoningLevel 原生档值（如 low / disabled / adaptive）
     * @return 补丁对象（键固定为字符串，值可为字符串/布尔/数字/嵌套对象/数组）
     * @throws OptionMapException 表达式不合法，或求值结果不是对象
     */
    public static Map<String, Object> evaluate(String expression, String reasoningLevel) {
        OptionMapParser.Node node = compile(expression);
        Object value = eval(node, reasoningLevel);
        if (!(value instanceof Map<?, ?> map)) {
            throw new OptionMapException("整个表达式的结果必须是一个对象（形如 {\"...\": ...}），"
                + "现在算出来的是 " + typeName(value), -1);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            out.put(String.valueOf(e.getKey()), e.getValue());
        }
        return out;
    }

    private static OptionMapParser.Node compile(String expression) {
        if (expression == null || expression.isBlank()) {
            throw new OptionMapException("表达式是空的", 0);
        }
        return CACHE.computeIfAbsent(expression, OptionMapParser::parse);
    }

    private static Object eval(OptionMapParser.Node node, String level) {
        if (node instanceof OptionMapParser.Lit lit) {
            return lit.value();
        }
        if (node instanceof OptionMapParser.Var) {
            return level;
        }
        if (node instanceof OptionMapParser.Not not) {
            return !asBoolean(eval(not.inner(), level), "!");
        }
        if (node instanceof OptionMapParser.Logic logic) {
            boolean left = asBoolean(eval(logic.left(), level), logic.and() ? "&&" : "||");
            if (logic.and() && !left) {
                return Boolean.FALSE;
            }
            if (!logic.and() && left) {
                return Boolean.TRUE;
            }
            return asBoolean(eval(logic.right(), level), logic.and() ? "&&" : "||");
        }
        if (node instanceof OptionMapParser.Compare compare) {
            Object left = eval(compare.left(), level);
            Object right = eval(compare.right(), level);
            boolean equal = sameKind(left, right) && left.equals(right);
            return compare.negated() != equal;
        }
        if (node instanceof OptionMapParser.Ternary ternary) {
            boolean cond = asBoolean(eval(ternary.cond(), level), "? :");
            return eval(cond ? ternary.whenTrue() : ternary.whenFalse(), level);
        }
        if (node instanceof OptionMapParser.Obj obj) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (int i = 0; i < obj.keys().size(); i++) {
                out.put(obj.keys().get(i), eval(obj.values().get(i), level));
            }
            return out;
        }
        if (node instanceof OptionMapParser.Arr arr) {
            List<Object> out = new ArrayList<>(arr.items().size());
            for (OptionMapParser.Node item : arr.items()) {
                out.add(eval(item, level));
            }
            return out;
        }
        throw new OptionMapException("不支持的表达式节点", -1);
    }

    private static boolean asBoolean(Object value, String where) {
        if (value instanceof Boolean b) {
            return b;
        }
        throw new OptionMapException(where + " 两边必须是布尔值，现在是 " + typeName(value), -1);
    }

    /** 只允许同类型比较（字符串对字符串、布尔对布尔），跨类型直接报错而不是悄悄为 false */
    private static boolean sameKind(Object a, Object b) {
        if (a == null || b == null || a.getClass() != b.getClass()) {
            throw new OptionMapException("== 两边类型不一致：" + typeName(a) + " 与 " + typeName(b), -1);
        }
        return true;
    }

    private static String typeName(Object value) {
        if (value == null) {
            return "空值";
        }
        if (value instanceof String) {
            return "字符串";
        }
        if (value instanceof Boolean) {
            return "布尔值";
        }
        if (value instanceof Number) {
            return "数字";
        }
        if (value instanceof Map<?, ?>) {
            return "对象";
        }
        if (value instanceof List<?>) {
            return "数组";
        }
        return value.getClass().getSimpleName();
    }
}
