# Trove 品牌

## 命名

- **Trove**：英文中“珍藏、宝库”之意，引申为把多个应用源的应用收进同一个地方。
- 以 T 作为核心识别符号；包名 `com.app.market`、已保存数据路径和 Git 仓库地址保持不变，避免升级与数据迁移成本。

## 图形

- 极简几何单体圆润 **T** 形标识：浅色为钴蓝底 + 纯白图形，深色为纯黑 OLED 底 + 天蓝图形，无多余外框嵌套。
- T 对应 Trove 首字母，圆头等宽笔画（14px）在小尺寸下依然锐利清晰。
- 单色层使用独立纯白 T 形矢量，支持 Android 13+ 动态取色 / 主题图标自动着色。
- 颜色：浅色钴蓝 `#2563EB` + 纯白 `#FFFFFF`；深色纯黑 `#000000` + 天蓝 `#60A5FA`。

## 资源

- `icon.svg` / `icon.png`：1024px 彩色图标，同时用于 Desktop 窗口图标。
- `icon-monochrome.svg` / `icon-monochrome.png`：单色层，支持 Android 13+ 主题图标。
- `preview.png`：默认、圆形遮罩、单色层、小尺寸与色板预览。
- Android 8–12 使用 `mipmap-anydpi-v26/ic_launcher.xml` 自适应图标；Android 13+ 使用 `mipmap-anydpi-v33/ic_launcher.xml` 的 monochrome 层。
