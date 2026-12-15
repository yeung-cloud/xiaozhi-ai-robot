INSERT INTO permission (code,name) VALUES ('face:manage','管理表情预设与审核');
INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM role r CROSS JOIN permission p WHERE r.code='ADMIN' AND p.code='face:manage';
CREATE INDEX face_library ON asset (type,owner_user_id,id);
CREATE INDEX binding_epoch ON device_binding_history (device_id,id);

SET @preset = '{"format":"tech.stackchan.face","version":1,"kind":"shape","name":"薄荷微笑","emotion":"HAPPY","colors":{"primary":"#a3f6dc","secondary":"#13344d"},"mouth":0.3,"canvas":{"left":60,"top":60,"width":200,"height":120},"shape":{"eyes":{"left":{"x":30,"y":33,"shape":"circle","radius":8,"eyelidWidth":16,"eyelidHeight":16},"right":{"x":170,"y":36,"shape":"circle","radius":8,"eyelidWidth":16,"eyelidHeight":16}},"mouth":{"visible":true,"x":100,"y":88,"minWidth":50,"maxWidth":90,"minHeight":8,"maxHeight":58}}}';
INSERT INTO asset(type,name,content_json,sha256,size_bytes,status)
VALUES ('FACE_JSON','薄荷微笑',@preset,UNHEX(SHA2(@preset,256)),OCTET_LENGTH(@preset),'APPROVED');

SET @preset = '{"format":"tech.stackchan.face","version":1,"kind":"shape","name":"晚安","emotion":"SLEEPY","colors":{"primary":"#ffe0b8","secondary":"#412f50"},"mouth":0,"canvas":{"left":60,"top":60,"width":200,"height":120},"shape":{"eyes":{"left":{"x":30,"y":33,"shape":"circle","radius":8,"eyelidWidth":16,"eyelidHeight":16},"right":{"x":170,"y":36,"shape":"circle","radius":8,"eyelidWidth":16,"eyelidHeight":16}},"mouth":{"visible":true,"x":100,"y":88,"minWidth":50,"maxWidth":90,"minHeight":8,"maxHeight":58}}}';
INSERT INTO asset(type,name,content_json,sha256,size_bytes,status)
VALUES ('FACE_JSON','晚安',@preset,UNHEX(SHA2(@preset,256)),OCTET_LENGTH(@preset),'APPROVED');
