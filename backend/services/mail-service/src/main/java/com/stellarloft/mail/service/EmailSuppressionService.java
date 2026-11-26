package com.stellarloft.mail.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.mail.vo.EmailSuppressionAdminItem;
import com.stellarloft.mail.vo.EmailSuppressionResponse;

/**
 * 邮件投递抑制：硬退信按邮箱地址写入，入队 / 投递双闸拦截偏好类邮件，换绑确认自动解除。
 *
 * <p>抑制粒度是邮箱地址（归一化小写），不是用户 —— 邮箱失效与账号无关，换绑即换地址。
 * 硬退信自动写入（{@link #recordBounce}）仍是唯一写入路径；管理端提供只读分页列表与按 id
 * 手工解除（round-25 起，见 backend/README 取舍 319–321）；手工新增 / 编辑仍不做。
 */
public interface EmailSuppressionService {

    /** 该邮箱是否在抑制列表（归一化后查询）；空值直接 false */
    boolean isSuppressed(String email);

    /** 硬退信写入；uk_email 幂等（重复硬退信静默吞掉） */
    void recordBounce(String email, Long userId, Long outboxId);

    /** 换绑确认解除（删除新地址的抑制行；无行静默） */
    void deleteByEmail(String email);

    /** 184 接口：按用户 ID 查本人注册邮箱的抑制状态（无邮箱 / 无行 → suppressed=false） */
    EmailSuppressionResponse statusOf(Long userId);

    /** 管理端分页列表（196，仅 ADMIN）：created_at 倒序；maskedEmail 用 MailMask.maskEmail 脱敏 */
    PageResult<EmailSuppressionAdminItem> adminPage(int page, int pageSize);

    /** 手工解除（197，仅 ADMIN）：按 id 物理删行（镜像换绑确认 deleteByEmail 语义）；行不存在返回 false */
    boolean releaseById(long id);
}
