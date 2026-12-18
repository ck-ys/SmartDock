package com.smartdock.assistant.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/** 个人数据清除选择（Q20-1）：categories 为空=清全部个人内容。 */
@Data
public class RetentionCleanupBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private List<String> categories;
}
