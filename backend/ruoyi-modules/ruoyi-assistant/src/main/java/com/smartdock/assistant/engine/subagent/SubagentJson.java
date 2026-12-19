package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 子智能体引擎内部 JSON 序列化单点（纯 Jackson，不用 Spring 的 JsonUtils——静态初始化在纯单测会炸） */
final class SubagentJson {

    static final ObjectMapper MAPPER = new ObjectMapper();

    private SubagentJson() {
    }

    static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }
}
