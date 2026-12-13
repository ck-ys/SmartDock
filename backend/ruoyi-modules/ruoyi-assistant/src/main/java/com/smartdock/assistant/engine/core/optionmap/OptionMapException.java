package com.smartdock.assistant.engine.core.optionmap;

/**
 * 补丁表达式不合法（词法/语法/类型/非法变量）。
 *
 * <p>{@code offset} 是表达式原文里的字符下标（0 起），前端"保存时校验"直接拿它
 * 标出运营写错的位置；{@code message} 保持人话，不带堆栈式术语。</p>
 */
public class OptionMapException extends RuntimeException {

    private final int offset;

    public OptionMapException(String message, int offset) {
        super(message);
        this.offset = offset;
    }

    public int getOffset() {
        return offset;
    }
}
