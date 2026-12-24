package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.KbDocument;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 知识库文档台账 Mapper（WP2）。所有 SQL 显式带 {@code tenant_id} 谓词。
 */
@InterceptorIgnore(tenantLine = "true")
public interface KbDocumentMapper extends BaseMapper<KbDocument> {

    @Select("SELECT * FROM kb_document WHERE tenant_id = #{tenantId} AND id = #{id} LIMIT 1")
    KbDocument selectByIdTenant(@Param("tenantId") String tenantId, @Param("id") Long id);

    @Select("SELECT * FROM kb_document WHERE tenant_id = #{tenantId} AND connection_id = #{connectionId}"
        + " ORDER BY create_time DESC, id DESC")
    List<KbDocument> selectByTenantConnection(@Param("tenantId") String tenantId,
                                              @Param("connectionId") Long connectionId);

    @Select("SELECT * FROM kb_document WHERE tenant_id = #{tenantId} AND connection_id = #{connectionId}"
        + " AND kb_id = #{kbId} ORDER BY create_time DESC, id DESC")
    List<KbDocument> selectByTenantConnectionKb(@Param("tenantId") String tenantId,
                                                @Param("connectionId") Long connectionId,
                                                @Param("kbId") String kbId);

    @Select("SELECT * FROM kb_document WHERE tenant_id = #{tenantId} AND connection_id = #{connectionId}"
        + " AND kb_id = #{kbId} AND content_hash = #{contentHash} ORDER BY create_time DESC, id DESC")
    List<KbDocument> selectByHash(@Param("tenantId") String tenantId,
                                  @Param("connectionId") Long connectionId,
                                  @Param("kbId") String kbId,
                                  @Param("contentHash") String contentHash);

    @Select("SELECT COUNT(*) FROM kb_document WHERE tenant_id = #{tenantId}")
    long countByTenant(@Param("tenantId") String tenantId);

    @Select("SELECT COUNT(*) FROM kb_document WHERE tenant_id = #{tenantId} AND connection_id = #{connectionId}")
    long countByTenantConnection(@Param("tenantId") String tenantId,
                                 @Param("connectionId") Long connectionId);

    @Select("SELECT COALESCE(SUM(size_bytes), 0) FROM kb_document WHERE tenant_id = #{tenantId}")
    long sumSizeByTenant(@Param("tenantId") String tenantId);

    @Insert("INSERT INTO kb_document"
        + " (id, tenant_id, connection_id, kb_id, external_doc_id, file_name, mime_type, size_bytes,"
        + " content_hash, upload_status, error_message, create_by, create_time, update_by, update_time)"
        + " VALUES (#{d.id}, #{d.tenantId}, #{d.connectionId}, #{d.kbId}, #{d.externalDocId},"
        + " #{d.fileName}, #{d.mimeType}, #{d.sizeBytes}, #{d.contentHash}, #{d.uploadStatus},"
        + " #{d.errorMessage}, #{d.createBy}, CURRENT_TIMESTAMP, #{d.updateBy}, CURRENT_TIMESTAMP)")
    int insertDocument(@Param("d") KbDocument doc);

    @Update("UPDATE kb_document SET external_doc_id = #{externalDocId}, upload_status = #{uploadStatus},"
        + " error_message = #{errorMessage}, update_by = #{updateBy}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id}")
    int updateUploadResult(@Param("tenantId") String tenantId, @Param("id") Long id,
                           @Param("externalDocId") String externalDocId,
                           @Param("uploadStatus") String uploadStatus,
                           @Param("errorMessage") String errorMessage,
                           @Param("updateBy") Long updateBy);

    @Update("UPDATE kb_document SET upload_status = #{uploadStatus}, error_message = #{errorMessage},"
        + " update_by = #{updateBy}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id}")
    int updateStatus(@Param("tenantId") String tenantId, @Param("id") Long id,
                     @Param("uploadStatus") String uploadStatus,
                     @Param("errorMessage") String errorMessage,
                     @Param("updateBy") Long updateBy);

    @Delete("DELETE FROM kb_document WHERE tenant_id = #{tenantId} AND id = #{id}")
    int deleteByIdTenant(@Param("tenantId") String tenantId, @Param("id") Long id);

    @Delete("DELETE FROM kb_document WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
