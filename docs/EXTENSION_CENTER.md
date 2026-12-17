# 扩展中心：组件、主题和社区语言包

插件中心仍管理现有官方功能插件。组件、主题和语言包走独立的数据分发链，不使用官方插件密钥，不加载进 Helper/Daemon 的代码加载器，也不改变投屏协议。应用没有连接引擎时，数据资源管理、浏览和语言选择仍然可用。

## 用户流程

- **应用小组件**：DeX 设置 → 扩展中心 → 组件 → 组件商店 → 应用小组件。仅列举已在本机安装、通过 Android 提供 AppWidget 的应用；绑定由 Android 系统确认。中心不下载这些应用。
- **社区组件**：先验证并安装资源包，再从 DeX 的组件商店 → 社区组件添加到当前桌面槽位或全局 Dock。时钟、日期和电量是宿主提供的只读数据。启动应用/组合的模板只能在用户编辑卡片、选定本机应用之后使用。两应用组合不替用户保存整套桌面布局。
- **主题**：先预览或安装，再点「应用外观」。方案只叠加强调色、Dock 玻璃和栏位图标风格。移除外观叠加会返回现有偏好，不会重写它们。
- **语言**：设备上各自设第一、第二、第三语言，也可跟随系统。安装不会改语言优先级。每个受支持的词条先按精确语言 → 同书写体系匹配 → 下一个优先项查找，最后使用内置语言。卸载或禁用包后，语言顺序和缺失的桌面/Dock 占位仍可保留。
- **更新**：正式版/测试版是发布渠道，不是信任等级。资源停用、卸载和恢复上个已验证版本在「已安装」里完成。撤销版本不可激活。内置合成样例不需要网络，也不是生产钥匙签发的第三方资源。

## 数据与信任

详见 [资源包格式](../shared/resourcepacks/README.md)。贡献者准备受限 JSON，使用稳定的 publisher/pack/component ID 和递增版本，提交不包含远程地址、脚本、任意 Intent、HTML、执行文件或敏感数据访问的组件。模板、展示区域、绑定和动作由宿主白名单固定。作者可以在自己的代码仓库维护源文件，但发布要经过目录审查，不能直接让客户端订阅任意地址或信任作者提供的钥匙。

审查普通语言键时，在仓库根目录运行以下只读导出与校验命令。第一条导出文件写入忽略的构建目录，不加会迁移源码的 `--apply`。

```sh
mkdir -p build
python3 scripts/resource-packs-language-keys.py --schema build/opaldesk-android-language-schema.json
node scripts/resource-packs-web-schema.mjs
python3 macos/OpalDeskMac/export-language-keys.py --check
```

内置样例可离线验证，**不代表公共目录已上线**。默认构建未配置生产目录与信任锚。

- [Android 主端](../helper/build.gradle.kts)和[独立接收端](../receiver/build.gradle.kts)分别读取 Gradle 参数 `opalResourcePackOrigin`（HTTPS 目录）与 `opalResourcePackPublicAnchor`（单独的 P-256 公钥）。目录与包的签名域不同；安装前还要核对目标端、渠道、版本、长度、完整信封摘要和撤销记录。签名私钥离线保管，不进源码或客户端。
- Web/Windows 默认只用内置样例；手动导入签名文件需要额外配置[受信公钥](../site/cast/js/resource_language_trust.js)。[macOS](../macos/OpalDeskMac/LANGUAGE-PACKS.md) 还要求逐包固定摘要。上述桌面端不拉取 Android 的远程目录。
- 样例只信任随构建固定的精确字节，不接受同名重签包。[Android 样例生成器](../scripts/resource-packs-samples.py)与[Web 样例生成器](../scripts/resource-packs-web-samples.py)使用临时测试密钥，能重写样例和校验数据；不要把生成器当作日常校验命令。需要重建时在隔离工作树检查旧样例的升级和回退。

## 翻译约束

- 使用文件导出的稳定键名；共享 `language.*`、`extensions.*` 及各端独立的 `android-host`、`android-cast`、`mac`、`windows`、`web` 命名空间。原 APK 的资源名也是稳定键（例如 `android-host.res.widget_store_title`）。
- 用具名参数而不是 printf；Android 旧资源的编号参数映射为 `{arg1}`、`{arg2}`，在各形态中保留同一组名字。窗口计数 `android-host.res.wm_apps` 以 `arg1` 选择复数形式，导出参考文案取 `other`。缺字段、类型不符、空词条、非法格式都会跳过该候选翻译。
- 纯文本通过原生或页面文本节点绘制。模板不控制链接、动作、授权提示、安装来源、设备信任等受信的安全文案。系统弹窗、原生确认和固定的应用标识仍由编译资源/系统提供。
- Android 贡献工具从实际应用资源、普通静态/参数化文案、设置、菜单和小组件注册表导出键与格式。Web/Windows 从编译词典导出普通键；Windows 原生托盘只开放 4 个普通入口标题，退出/配对等敏感动作保留内置文字。macOS 从四张编译词表导出普通菜单、状态和多类格式参数。各端只解析已存在且可安全翻译的键，未覆盖的旧硬编码或系统层保留可信中英文。
- 语言包详情中的缺项数只指扩展中心的基础界面，不是整套应用的翻译完成率。离线样例是部分译文，作者能按普通键 schema 扩充。新增页面应使用稳定的资源键。日期、路径、URI、系统正则及格式程序由代码和本地化系统控制，不能引用翻译文本作为表达式。
- 主端 Android 和新 Android Cast 用平台 ICU 的复数规则；老 Android Cast API 21–23 降级为 one/other。Web 使用浏览器 Intl；macOS 样例覆盖实际引入的、受限的具名数量词。接收桌面画面不需要给每个 Cast 客户端再安装桌面组件。

## 回归范围

必须验证无引擎管理、离线精确签名样例、错误签名/通道/包大小/非法 ID 拒绝、缓存和撤销、安装后显式选语言、三层词条 fallback、旧偏好迁移、长文案/RTL、原生安全提示、缺包占位恢复、组件原布局、现有官方投屏插件。没有设备时 JVM/Compose 和 Chromium 测试不替代真实 Android AppWidget、Windows 或外屏验收。
