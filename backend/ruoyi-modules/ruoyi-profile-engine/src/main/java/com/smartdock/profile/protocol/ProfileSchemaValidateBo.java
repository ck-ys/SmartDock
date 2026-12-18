package com.smartdock.profile.protocol;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 事件 schema 校验参数。
 *
 * @author smartdock
 */
@Data
public class ProfileSchemaValidateBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String eventName;

    private String schemaVersion;

    /** 前端输入框里的这段 Schema 定义；校验对象就是它，不再拿空载荷去查旧注册表。 */
    private Map<String, Object> schema = new LinkedHashMap<>();

    private Map<String, Object> props = new LinkedHashMap<>();

    private Map<String, Object> context = new LinkedHashMap<>();

    private Map<String, Object> traits = new LinkedHashMap<>();
}
