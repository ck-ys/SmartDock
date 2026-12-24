package com.smartdock.assistant.domain.gateway.kb;

import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbKnowledgeBaseVo;
import com.smartdock.assistant.domain.vo.KbTestResultVo;

import java.util.List;

/**
 * 外部知识库统一适配器契约（冻结，第二家接入不改上层）。
 *
 * <p>只做连接测试 / 列库 / 检索 / 列文档 / 上传 / 删除 / 重试；不调用外部问答接口生成答案，
 * 不写平台 mcp_server，不做自动同步与写入。凭据由调用方解密后传入，适配器不落库、不打印。</p>
 */
public interface KnowledgeProvider {

    /** 类型标识：WEKNORA / RAGFLOW / MAXKB / LANGCHAIN_CHATCHAT / QANYTHING */
    String type();

    /** 能力清单（是否支持检索 / 上传 / 删除 / 自动同步 / 写入，是否已适配） */
    ProviderCapabilities capabilities();

    /** 测试连接：返回四态 CONNECTED / UNAUTHORIZED / FAILED / UNCONFIGURED 与可读消息 */
    KbTestResultVo testConnection(KbConnection conn, String plainKey);

    /** 列知识库（只取 id / name / documentCount 等非敏感字段） */
    List<KbKnowledgeBaseVo> listKnowledgeBases(KbConnection conn, String plainKey);

    /** 检索（只取片段，不调外部问答） */
    KbSearchOutcome search(KbConnection conn, String plainKey, KbSearchQuery request);

    /** 列某知识库下的文档状态 */
    List<KbDocumentStatus> listDocuments(KbConnection conn, String plainKey, String kbId, int page, int size);

    /** 上传文档（临时文件直传） */
    KbDocumentStatus uploadDocument(KbConnection conn, String plainKey, String kbId, KbUploadFile file);

    /** 删除文档（异步接口按返回 task_id 记录；失败抛异常由上层保留台账） */
    void deleteDocument(KbConnection conn, String plainKey, String kbId, String externalDocId);

    /** 重试解析失败的文档 */
    void retryDocument(KbConnection conn, String plainKey, String kbId, String externalDocId);
}
