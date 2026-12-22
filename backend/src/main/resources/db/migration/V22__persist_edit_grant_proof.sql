-- 编辑授权凭证从「仅存在于 HttpSession」改为按用户持久保存。
-- 解决的实际问题：会话过期、换标签页或重新登录后必须重新输入编辑码，用户会误以为已经解锁。
-- granted_until 记录本次解锁的到期时间；管理员把截止时间调早或清除验证码即可即时撤销。
ALTER TABLE user_edit_grant_policy
    ADD COLUMN granted_until DATETIME(6) NULL AFTER grant_expires_at;
