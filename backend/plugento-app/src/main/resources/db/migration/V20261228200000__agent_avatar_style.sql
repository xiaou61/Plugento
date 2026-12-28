-- Agent 动效头像外观（Bloub 预设：shape / color / material / expression）；NULL = 默认外观（蓝色圆形扁平自然表情）
ALTER TABLE agent_profiles ADD COLUMN avatar_style_json JSON NULL AFTER icon;
