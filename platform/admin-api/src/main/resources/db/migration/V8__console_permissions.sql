INSERT INTO permission (code,name) VALUES
    ('user:manage','管理用户'), ('persona:manage','管理角色模板'),
    ('audit:read','查看审计日志'), ('parameter:manage','管理系统参数');
INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM role r CROSS JOIN permission p
WHERE r.code='ADMIN' AND p.code IN ('user:manage','persona:manage','audit:read','parameter:manage');

INSERT INTO persona(name,system_prompt,language,voice_provider,voice_id,greeting)
VALUES ('小智','用简洁、温暖的语言回应，每次只问一个问题。','zh-CN','apiyi','','今天想聊点什么？');
