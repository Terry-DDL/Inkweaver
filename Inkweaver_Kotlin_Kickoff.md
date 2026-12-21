# 织墨 Inkweaver ｜ Kotlin 开工手册

2026 年 12 月 20 日 · Terry 单人参赛 · 80 小时预算 · 第 50 小时或 1 月 15 日前争取可提交，以先到者为准

**自由画题，统一水墨风格。** 首选 PICO Spatial SDK 原生 Kotlin。首个 30 秒演示选用云鲸山水。抓住鲸背的不同位置，山峰应在对应位置升起。用户入画后，必须能在空间里认出刚才改出的山形。第 12 小时核对技术可行性，第 20 小时检验这段体验。具体工时为建议，不是已完成的进度。

### 第 39 题更新 · 两条线同时验证

第一轮在 0–12 小时内给视觉盲测预留约 1 小时人工时间，计入 80 小时。Codex 继续验证几何和 PICO。另一台电脑用独立 Claude 会话处理匿名画稿，首轮只检查识别和构图建议。保留原始答复和作者意图对照，不能用文字建议证明最终画面更美。

同一题材分别用细画、简笔和有意含混的轮廓测试。若简笔被擅自改换主体，先收紧演绎范围。模型不能判断时保留笔迹。只有实际画面能用同稿、同机位对照后，才决定是否把模型接入运行时。保留离线路径，入画无需等待远程回复。

### 第一段实录的构图

| 时间 | 画面与动作 | 旁观者能看出什么 |
|---|---|---|
| 0–5 秒 | 斜侧方看一尾留白的水墨鲸。选取背上的一笔，墨线在远处勾出初始山脊 | 山形源自鲸背 |
| 5–14 秒 | 先轻拉左段，再提起右段，回压一小截 | 局部峰高跟手改变，松手后保留。侧面能看见墨线离纸 |
| 14–19 秒 | 回到原画视角，停一拍 | 鲸背轮廓依旧完整，远山已有明显高低差 |
| 19–27 秒 | 触发入画，纸边消散，近雾掠过，远山展开 | 同一座山从画纸延续到身边 |
| 27–30 秒 | 微微侧移，鲸与远山产生视差 | 用户亲手改变的高峰仍在原来那一侧 |

以上秒数是分镜建议。允许随时停下、反向提拉和复位。重复录制时交换左右峰高，其他构图、机位与装饰种子保持一致。给独立审查者看无字幕实录前，先不要给他这张表。

## 1　今天到哪了

- 已建独立本地 Git 工作区，配有忽略规则、三组输入、离线投影检查与环境检查。只有坐标验证通过。
- 未安装 PICO CLI 与模拟器，未创建 Kotlin 工程，未产出 APK，未创建远端或推送。此前的离线研究和本轮参考程序不能作为模拟器证据。
- 本次检查机器为 M4 Air 16 GB。可用空间约 32 GB。PICO 原生模拟器安装页列出 32 GB 磁盘门槛，建议预留至少 12 GB 可用内存。建议先把可用磁盘提高到 50 GB 左右，为镜像、构建缓存和录屏留出余量。该目标是项目建议。不要自动清理个人文件。
- 本次终端里 npm 和 GitHub 域名解析失败。只说明这个执行环境的情况。先在实际执行安装的终端复测。GitHub 可以晚些连接，npm 和 PICO 下载通道影响安装。

## 2　第一天照着做

### 第一步　确认工作目录

如果使用原 Mac，在终端进入下方路径。若从 ZIP 在别处解压，改成实际的 Inkweaver 目录。解压包不含 .git，已在原 Mac 建好的仓库不需要再次解压。不要在个人主目录创建项目。

```bash
cd "$HOME/Documents/Codex/2026-12-18/new-chat-5/Inkweaver"
python3 tools/preflight.py
python3 tools/verify_lights.py
```

cd 只改变当前终端的工作目录。第一条 Python 命令读磁盘、查工具路径、测试两处域名能否解析，不登录或安装。第二条读取 JSON，逐点检查双灯投影，应看到 PASS、384 samples、768 projected points。未装 SDK 时 pico-cli 和 adb 未找到是预期结果。

### 第二步　打开安装条件

先检查系统设置里的「通用 → 储存空间」。优先转移你认得且有备份的大文件。关闭暂时不用的 IDE 和多余浏览器窗口。第一次只跑 Codex、一个终端和一台模拟器。活动监视器里观察内存压力和交换空间是否持续增加。

```bash
npm view @picoxr/pico-cli version
```

预期输出一个版本号。这条命令查询 npm 包信息，可能更新本地缓存。若提示 ENOTFOUND，先对比普通终端和代理终端的结果。两边结果不同时优先处理执行环境的联网权限。不要因此重置 GitHub 凭据。无法解析域名时不反复安装。

### 第三步　只装一条工具链

以下命令是后续操作说明，尚未执行。确认磁盘和网络后由一个人或一个代理顺序执行，每一步成功才进入下一步。无需先手动装 Android Studio、独立 Kotlin 编译器和 Unity。已有 Java 22 不代表一定与模板兼容，按模板的 Gradle 与 JDK 要求核对，优先做项目级调整。

```bash
npm install -g @picoxr/pico-cli
pico-cli setup
pico-cli doctor --format json
pico-cli project create --help
```

第一行把工具加入当前 npm 的全局工具目录。第二行会配置用户级工具、下载依赖，选择 Codex，先读提示再允许修改。第三行列出环境诊断，最后一行核对本机参数。卸载 CLI 可以用 npm uninstall -g @picoxr/pico-cli，但不会自动还原 setup 安装的所有依赖。不要用 sudo 强行修复权限。

### 第四步　建空白沉浸场景

确认当前为仓库根目录、pico 子目录尚不存在，再执行。模板名称 stage 对应全空间场景，适合从画卷进入山水。包名 dev.inkweaver.app 暂定。若本机版本的帮助不同，以实际版本为准。禁止覆盖现有目录。

```bash
pico-cli project create --sdk-type spatial --template stage --dir "$PWD/pico" --name Inkweaver --package dev.inkweaver.app --format json
pico-cli project detect --project "$PWD/pico" --format json
pico-cli project configure --platform spatial --project "$PWD/pico" --agent-tool codex --format json
```

第一行创建独立的 Android 项目。第二行检查 CLI 是否认出它。第三行配置项目级工具。记录 CLI、SDK、Gradle 和 JDK 版本。检查是否有嵌套 Git 仓库或机器专属路径，发现后先处理再提交。若中断，先查文件和 detect 结果，避免重复生成。

### 第五步　跑通第一个 APK

```bash
pico-cli emulator install
pico-cli emulator create
pico-cli emulator start --watch
```

依次下载模拟器、创建一台虚拟设备、启动并保持连接。已存在的设备直接复用。若 watch 持续占用终端，保留它，在第二个终端进入仓库的 pico 目录。下方命令在 pico 目录执行。

```bash
./gradlew assembleDebug
```

Gradle 是项目自带的构建工具。看到 BUILD SUCCESSFUL 后确认实际生成的 APK 路径，记录当前设备 ID。下面的 DEVICE_ID 先换成实际值，模块名或文件名不同时按生成结果替换。只安装到这台测试模拟器。

```bash
pico-cli app install app/build/outputs/apk/debug/app-debug.apk --device DEVICE_ID
pico-cli app launch dev.inkweaver.app --device DEVICE_ID
```

先确认空场景能启动、关闭和再启动，再加一个可抓取物体。若空场景黑屏，先查构建日志、设备连接、应用启动日志。空模板失败时无法判断水墨的渲染能力。记录失败原因、版本及解决方法，脱敏后再留作参赛证据。

## 3　什么时候算做完

| 累计投入 | 工作 | 通过证据 |
|---|---|---|
| 0–4 h | 安装条件核对，官方 Stage 模板，抓取与重置 | APK 冷启动，连续三次拖动、松手、再抓取，保留 10 秒实录。基础环境未通先处理安装问题 |
| 4–8 h | 一段可编辑鲸背与联动山脊 | 同一处先浅拉、再深拉、回压，峰高随动。原画视角轮廓稳定，斜侧能看到墨线离纸 |
| 8–12 h | 最简转场与层次 | 两次不同的提拉结果在入画前后均可辨认。记录模拟器卡顿、白边与误触，决定技术路线 |
| 12–20 h | 打磨约 30 秒片段，先保鲸背质感、远山和留白 | 录两次同机位不同山形的连续操作，盲看者能指出哪一笔改变哪一座山。再由人现场指定一次从未录过的提拉位置验证 |
| 20–32 h | 片段通过后补基础绘画、撤销、断开联动、保存与重开 | 自己画的一段墨线也能造景。重新打开后，已联动与已断开的两类景物行为均正确 |
| 32–40 h | 纸墨、空间层次、音画和初次引导 | 初次体验者无讲解完成一次提拉和入画，听不到声音也能理解前因后果 |
| 40–50 h | 冻结首个可提交版本 | 干净安装、完整流程、英文视频和说明、访问权限、许可证与开发证据均经检查。保存该 APK 与源代码版本，发布由 Terry 决定 |
| 50–64 h | 按盲测修最弱项，优先艺术与手感 | 固定输入比较前后两版，保留更稳、更容易读懂的版本 |
| 64–72 h | 视剩余风险择一补强：悬浮纸改景、高清成画或只读参观 | 新增内容必须单独可回退。若前期 AI 实验已通过同稿画面对照，也可选择优先集成，保留离线回退 |
| 72–80 h | 独立审片、回归与最终材料 | 提交候选版从冷启动完整复测。更新实录与说明，出现回归时保留第 50 小时版本 |

若实录看不清因果，先调构图和输入反馈。若只有墨带或透明层失效，先复现最小场景并降级。空模板失败时先排环境，不立刻换引擎。到第 20 小时仍无法辨认自己改变的山峰，暂停扩展，先保住一段可解释的联动。

## 4　把任务切开，避免重复烧额度

只开一个主开发和最多一个辅助。Codex 保持一份实际可运行工程。Kiro、Antigravity 有独立产物才启动，不能各建一套应用。Fable 默认零调用。Terry 每个里程碑只需要决定画面是否值得保留，以及最影响理解的一处问题。

| 工具 | 可以改 | 禁止改 |
|---|---|---|
| Codex | pico/、集成、模拟器、主线、验收与修复 | 未获授权发布或覆盖其他人的工作 |
| Kiro | tests/reference/ 的独立反例、边界测试 | 应用工程、公共输入和原始参考程序 |
| Antigravity | art/studies/ 的原创纸纹、墨色与构图实验 | 工程配置、手势、几何数据 |
| Fable | 只读审片或截图点评，优先在 30 秒片段可看时使用一次 | 直接改主线、重做全套方案 |

**GitHub 的作用。** 同一台电脑先在本地开发即可。要另一台电脑协作时，再由 Terry 确认个人私有仓库和访问权限。聊天里的 GitHub 同步只足够读取已同步分支。要写代码，还需要支持写入的执行工具和权限。先让对方读出 README 中的测试名称或当前标记，再判断是否需要发分支。私有仓库也不要上传密钥、签名、个人录屏和未脱敏日志。

如果两位工具必须同时改文件，先由 Codex 在干净且已有提交的仓库根目录创建独立工作目录。下列命令只在分工真正开始时使用一次。顺序工作可直接交接文件，不必启用并行。

```bash
git worktree add -b test/lights ../Inkweaver-tests main
git worktree add -b art/ink ../Inkweaver-art main
```

第一行给 Kiro 创建测试分支和独立目录，第二行给 Antigravity 创建美术分支和独立目录。它们共享历史，各自拥有独立文件。每名助手只提交自己负责的路径。Codex 先检查变动和结果，再逐个合并、复测。普通聊天若看不到本机目录，直接交接三组 JSON 和需求即可。不要让不同代理同时操作同一模拟器。

### 可复制的第一批任务

**Codex，先发这条**

> 只做 Inkweaver 第 0–4 小时。读 README、AGENTS 和手册第二节。复查磁盘与联网，先报告安装会改哪些内容。安装条件与授权就绪后，用 PICO Spatial SDK Kotlin Stage 跑通空 APK，再做一个大目标的抓取、松手、再抓取、重置。回报版本、真实运行证据和第一个阻塞点。不要加水墨、粒子、第二引擎或远端发布。

**Kiro，第 4 小时再发**

> 只读任务卡及 fixtures/ridges.json，先用未知曲线独立推演原画视角、侧移、回压和断开联动时的预期。写好预期再看候选代码，检查边界与非法输入。找能推翻假设的最小反例。只在 tests/reference/ 交付一个无外部依赖的可运行检查和结论，列明未验证部分。不碰 SDK。

**Antigravity，第 8 小时或灰模稳定后再发**

> 用同一条鲸背分别拉高左侧、右侧，做两套原创新水墨构图研究。A 用湿墨远岫和大留白，B 用干笔近岩和雾谷。每套都交左右峰两幅同机位小样，保持鲸背与峰高对应关系。标识哪层是贴图、哪层需动态轮廓，写明素材来源。只改 art/studies/，不要给主程序加依赖。小样仅供选择风格。

**Fable，灰模通过后按需发**

> 只看这两条静音实录，你认为用户刚才改变了什么？哪一个镜头最像预制动画？如果只能改一处，你会改哪里？最多 150 字。不读之前的选题报告，不重新调研，不写代码。

**每次交接只交五项**　改了什么、如何复现、真实通过项、未验证项、下一步。保存有价值的原始提示、代码差异、失败记录和人工取舍，所有演示用真实 APK 录屏。

## 5　鲸背联动的离线验证

复用原双灯的射线投影。原视点是固定的几何参照，创作者走到侧面可以看见离纸深度。第二个投影只提供山高计算，场景中不必出现第二道影子。

参考试验用纸距 D = 2 米，两个投影中心竖直间距 b = 0.6 米。纵深 d 表示向观察者方向离开纸面的轴向距离。沿原视线移动样点，原画视角不变。第二投影在纸面上的高度为原曲线高度加 b × d ÷ (D − d)。参考程序暂限 0 至 0.4 米，实际手势范围与远山比例待实测。

在仓库根目录执行 `python3 tools/verify_whale.py`。它检查一段弧线的局部拉伸、侧视差、数值样例及无效深度。`python3 tools/verify_lights.py` 继续检查早期平水线案例。离线测试不能证明笔触宽度、双眼效果、帧率、存档或联动解除已经实现。

## 官方核对入口

- [CLI 安装与初始化](https://developer.picoxr.com/document/pico-cli/quickstart-common/) · [Spatial 工程](https://developer.picoxr.com/document/pico-cli/quickstart-spatial/) · [命令参考](https://developer.picoxr.com/document/pico-cli/command-reference/)
- [模拟器安装要求](https://developer.picoxr.com/document/spatial-toolkit/install-pico-emulator/) · [SDK 发行说明](https://developer.picoxr.com/document/spatial-sdk/release-notes/)
- [动态网格](https://developer.picoxr.com/spatial-api/6.2.8/spatialpack/core/com.pico.spatial.core.ecs.resource/-mesh-resource/update-raw-mesh-vertex-buffer.html) · [粒子组件](https://developer.picoxr.com/spatial-api/6.2.8/spatialpack/core/com.pico.spatial.core.ecs/-particle-component/index.html) · [Shader Graph 材质](https://developer.picoxr.com/spatial-api/6.2.8/spatialpack/core/com.pico.spatial.core.ecs.resource/-shader-graph-material/index.html)
- [GitHub 同步说明](https://support.claude.com/en/articles/10167454-use-the-github-integration) · [比赛规则](https://pico-space-program.devpost.com/rules)
