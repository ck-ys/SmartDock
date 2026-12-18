package com.smartdock.shared.invite.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.io.Serial;
import java.util.Date;

/**
 * 成员邀请 sys_user_invite（Q5-1）。
 *
 * <p>只存令牌的 SHA-256 哈希；过期与消费判定一律用数据库时钟（clock_timestamp）在 SQL 里完成，
 * 避免应用机时间漂移导致链接提前失效或超期可用。</p>
 *
 * @author smartdock
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_user_invite")
public class UserInvite extends TenantEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 令牌 SHA-256 hex（64 位），不存明文 */
    private String tokenHash;

    /** 邀请人账号 ID */
    private Long inviterUserId;

    /** 注册后绑定的角色（默认同租户 member） */
    private Long roleId;

    /** 过期时间（DB 时钟写入：插入时 +24 小时） */
    private Date expireAt;

    /** 被消费时间；非空后不可再用 */
    private Date usedAt;

    /** 消费该邀请注册出来的账号 ID */
    private Long usedByUserId;

    /** 撤销时间；仅待使用邀请可撤销 */
    private Date revokedAt;
}
