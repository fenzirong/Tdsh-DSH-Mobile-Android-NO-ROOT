# 更新日志

本项目是 [DeepSeek Harness](https://github.com/deepseek-ai) 的**非官方**安卓封装。
版本号对应 APK 的 `versionName`，`versionCode` 每次递增 —— 同签名，可直接覆盖安装，
不会清空手机上的容器、API Key 与白名单。

---

## v0.4.24-fz1

（`versionCode 75 → 76`。**只改首次初始化时的一条 npm 安装命令，不改任何功能行为** —— 同签名，可直接覆盖安装，
容器、API Key、白名单都不动。）

修的是**新用户第一次进不去**：装完 App、点初始化，日志里出现

```
npm error code ETARGET
npm error notarget No matching version found for @deepseek-ai/dsh@*
```

`@deepseek-ai/dsh` 目前只发预发布版，`dist-tags.latest` 指向的也是预发布版本（如 `0.2.2-rc.5`）。
npm 10+ 对**不带 tag** 的包名按 `*` 做 semver 匹配，而 `*` 默认不匹配任何预发布版本（`-rc.5` 这种），
于是「明明包在仓库里，却报找不到版本」—— 一次装不上，用户就卡在初始化那一步。

修法是把包名写成显式的 tag：`@deepseek-ai/dsh@latest`。带 `latest` 时 npm 走 tag 解析而不是 `*` 范围匹配，
不再套 pre-release 排除规则：

| | 命令 | 结果 |
| --- | --- | --- |
| 改前 | `npm install -g @deepseek-ai/dsh` | 按 `*` 匹配，跳过 `0.2.2-rc.5` → `ETARGET` |
| 改后 | `npm install -g @deepseek-ai/dsh@latest` | 按 `latest` tag 解析 → 装上 `0.2.2-rc.5` |

**兼容正式版**：等上游把 `latest` 指到正式版（如 `0.2.2` / `0.3.0`）之后，同一条命令照旧装正式版，
不需要再改代码 —— 这里跟的是 tag，不是写死的版本号。

## v0.4.23-fz1

（`versionCode 74 → 75`。**只动体积与开屏观感，不改任何功能行为** —— 同签名，可直接覆盖安装，
容器、API Key、白名单都不动。）

主题：**把包瘦下来，把开屏做漂亮**。三处减法（R8 收缩、WebP 重编码、插件包重压）+ 一处重写（开屏动画）。

| 改动 | 省在哪 | 代价 |
| --- | --- | --- |
| `release` 开 R8 收缩（不混淆）+ 资源裁剪 | 第三方死代码与无引用资源整片消失 | 构建慢一点；靠 `-dontobfuscate` 保证反射调用不受影响 |
| 悬浮球 9 张 WebP 重编码 | 1,140.8 KB → 185.6 KB，立省 955 KB | 无（透明通道完整保留） |
| 内置插件包与分享/源码包重压 | 同样的内容，更小的 `tar.gz` / `zip` | 打包脚本多花几秒 |
| 开屏动画重写为 Orbital Precision | 收尾 600ms → 380ms，等待期降功耗 | 无 |

### ① APK 体积大幅压缩（R8 只收缩、不混淆）

`release` 打开 `minifyEnabled true` + `shrinkResources true`，同时新增 `app/proguard-rules.pro`。

关键决定是**关掉三件事里的第三件**：R8 = shrinking + optimization + obfuscation，这里只开前两件。
`-dontobfuscate` 把混淆彻底关掉，所以类名/方法名一个都不变：

- `DshAndroid` 那 **23 个 `@JavascriptInterface`** 方法全名保留 —— WebView 的
  `addJavascriptInterface` 是按「字符串 + 反射」找方法的，一旦改名就是"能编译、装得上、点了没反应"；
- App 自己所有类（`-keep class com.dsh.tdsh.** { *; }`）整包保留，体积代价远小于踩坑概率。

既然不混淆，R8 的价值就纯粹在**删第三方死代码**：

| 来源 | 被裁掉的部分 |
| --- | --- |
| `commons-compress` 1.26.2 | 只为解 rootfs 的 `.tar.gz`，7z / xz / zstd / brotli / arj 等格式实现成片消失 |
| `androidx.core` 1.13.1 | 只为 `FileProvider`，Notification / Location / Text / Widget 等组件全部剪掉 |
| `kotlin-stdlib` | Shizuku 带进来的，未用到的扩展函数一并清除 |

配套还有三处：`resourceConfigurations` 只留 `zh` / `en`（其余语种资源不进包）、
打包时排除冗余 `META-INF`、以及去掉 Kotlin 元数据。收缩规则用
`proguard-android-optimize.txt`（带 optimize 规则，做方法内联与常量折叠）而不是只有 shrink 的
`proguard-android.txt`。

### ② 悬浮球素材瘦身 83.7%

9 张 `ball_s01.webp` … `ball_s09.webp` 全部重编码：

| | 之前 | 之后 | 差 |
| --- | --- | --- | --- |
| 9 张合计 | 1,140.8 KB | 185.6 KB | **-955 KB（-83.7%）** |

**透明通道完整保留** —— 这些是悬浮球的圆形素材，去掉 alpha 就直接变方块，所以编码参数是按
"有损但保住 alpha"那一档定的，不是无脑拉低质量。

### ③ 压缩包优化

- `plugin/build-tgz.ps1` 升级到 **gzip level 9**，并且**自动择优重建**内置插件包：
  `tar.exe -z` 默认只到 level 6，脚本会生成 level 9 候选、比对体积后选用更小的那个，再替换内置资产；
- `tools/make-share-package.ps1` / `tools/make-source-package.ps1` 的 `Compress-Archive`
  统一加 `-CompressionLevel Optimal`。

内置的两个 tgz（`dsh-phone-1.0.5.tgz`、`dsh-phone-files-1.0.2.tgz`）因此被重压了一遍。

### ④ 全新开屏启动动画（Orbital Precision）

`TdshSplashView` 整个重写，四个阶段：

| 阶段 | 时间 | 内容 |
| --- | --- | --- |
| 1 核心点火 | 0 – 450ms | 柔和径向辉光从中心绽放，鲸鱼标 0.72 → 1.0 带轻微回弹 |
| 2 双环与字标 | 300 – 1050ms | 64dp 外环（12 道刻度）画入、52dp 内弧 SweepGradient 扫入、字标浮起 |
| 3 低功耗呼吸 | 就绪前 | `invalidate()` 节流到 **20fps**，内弧 2.8s/圈缓掠，呼吸感不靠满帧硬撑 |
| 4 收尾 | `collapse()` | **380ms**（原 600ms）60fps 全速，环外扩 1.0 → 1.28 并淡出 |

两个硬约束：

- **不卡死、不抢容器 CPU**：等待期降到 20fps，只有用户真正盯着看的前奏与收尾跑满 60fps；
- **全链路零分配 `onDraw`**：画笔、`Path`、几何缓存全部是成员字段复用，逐帧不 new 任何对象，
  避免开屏这段最敏感的窗口里触发 GC。

---

## v0.4.22-fz1

（`versionCode 73 → 74`。**只动冷启动路径，不改任何功能行为** —— 同签名，可直接覆盖安装，
容器、API Key、白名单都不动。）

主题：**把启动路上那些"每次都要重做一遍"的事全部变成一次性**。

| 改动 | 省在哪 | 代价 |
| --- | --- | --- |
| tawcroot **默认启用** | 去掉每次 `stat` 一次 ptrace 停进程 | 首次启动多一次自检（25 秒上限，只此一次） |
| `node-linker=hoisted` 自动写入 | 符号链接 501 → 0，解锁 `--preserve-symlinks` | 依赖要按扁平布局重装一次 |
| 资产按 versionCode / 内容去重 | 不再每次启动重写几十 MB、重跑 chmod | 升级后首次启动照旧完整跑一遍 |
| 前置四组共享 30 秒总预算 + 常驻服务延后 8 秒 | 启动不再被慢机器上的单组拖死 | 常驻服务晚 8 秒起（看护线程会补） |
| WebView 垫片换 `textContent` / 早退停表 | 不再每 5 秒拼一遍几 MB 字符串、不再空转 | 无 |
| 插件自检改 `setImmediate` + `fs.promises` | 自检不阻塞启动主线程 | 无 |

### ① tawcroot 默认打开，但先过 6 项安全闸门

上一版（0.4.19）把 tawcroot 接进来时是**默认关闭**，原因是"没在真机验证过就不默认开"。
这一版改成**默认启用**，因为闸门才是真正的安全网 —— 它现在每次都跑：

| # | 闸门 | 不过的后果 |
| --- | --- | --- |
| 1 | 硬链接（`ln` 后可读、`st_nlink ≥ 2`） | 原子写与 pnpm 布局都会坏 |
| 2 | 符号链接（`ln -s` + `readlink`） | `node_modules` 链接树坏 |
| 3 | execve（`node -e 0`、`sh -c`） | 起不了 node / bash 工具 / npm |
| 4 | `/proc` 可读 | 进程探测与诊断全废 |
| 5 | `/sdcard` 绑定可写可读 | 工作区与「手机文件」插件废 |
| 6 | pnpm（已装则必须能跑） | 插件市场前置条件不满足 |

三个配套细节：

- **探针超时 25 秒**：慢机器上自检本身不能变成新的"卡启动"，到点即判失败；
- **缓存快路径可执行校验**：结论按 versionCode 缓存，但缓存命中时仍会验一次
  `tawcroot` 二进制**可执行**（升级后 asset 被换/权限丢了会立刻发现，而不是"缓存说能跑"）；
- **失败永久回落 PRoot**：任一项不过就把 `runtime_mode` **永久**改写成 `proot` 并记下原因，
  之后的启动直接走 PRoot，不再每个版本重撞一次同样的不兼容内核。

也就是说：**最坏情况是"没变快"，而不是"插件市场坏了"或"每次启动都白等 25 秒"。**

### ② 首装与内核升级都写入 `node-linker=hoisted`

`--preserve-symlinks` 只在**依赖树里一个符号链接都没有**时才是纯收益（否则同一个包会经两条
路径解析成两个实例，是 pnpm 布局下的已知坑）。而 0.4.16 的真机 profile 已经钉死：
`lstat + realpath` 合计 **17.2%** 全来自符号链接。

所以两处入口都自动补上这一行（**幂等**，注释行不算配置）：

| 入口 | 方法 | 时机 |
| --- | --- | --- |
| 首次安装 | `Region.applyNpmrc` | 写 `~/.npmrc` 时一并落 `node-linker=hoisted` |
| 内核升级 | `KernelUpgrade`（`ensureHoistedLinker`） | 装/升之前先补，升完依赖就是扁平布局 |

切到扁平布局后符号链接 501 → 0，`--preserve-symlinks` 于是自动生效，Node 每 import 一次
就省掉一对 `lstat + realpath` —— 这是 profile 里占比最大的那一块。

### ③ `prepareProot()` / `installPhoneTools()` 按 versionCode 与内容去重

原来每次启动都会：把 `proot`、两个 `.so`、phone CLI 与 `AGENTS.md` 重新写一遍，
再逐个 `chmod`。这些文件加起来几十 MB，写盘 + 权限设置全在**起容器之前**的关键路径上。

现在两级判重：

| 判据 | 命中条件 | 用途 |
| --- | --- | --- |
| 版本戳 | 戳里的 versionCode == 当前 APK 的 versionCode | 升级后自动重跑一次 |
| 内容比对 | 长度 + 摘要一致 | **改了 asset 却忘了升 versionCode 也不会漏更新** |

于是稳态启动里这一整段变成"读一个戳 + 比一次内容"，不写盘、不 chmod。

### ④ `DshService` 前置四组：共享 30 秒墙钟预算

四组前置（proot / 手机桥 / 插件 / 挂载点）本来就并行，但原来**各有各的超时**，
慢机器上最慢的那一组能把启动拖到分钟级。现在它们共用一个 **30 秒墙钟预算**
（`PREFLIGHT_BUDGET_MS`）：到点就带着"哪一组没完成"的结论继续往下走，而不是继续等。

配套两条：

- **常驻服务延后 8 秒启动**（`SERVICES_DELAY_MS` + `deferServices`）——
  它每次 `ensure` 都要 spawn 一次 `proot + bash`，正撞首屏加载最吃 CPU 的窗口；
  看护线程一分钟内会补，所以晚 8 秒没有任何功能后果；
- **`Services` 空清单不建线程** —— 老写法先 `new Thread(...)`、进了线程才发现
  "一个启用的服务都没有"；现在先筛出待启动清单，**空清单直接返回**。

`Services.startEnabled` 另外加了 20 秒总预算（`START_ALL_BUDGET_MS`）：单次最多等 12 秒，
服务一多会叠成 N × 12 秒，超出的交给看护线程。

### ⑤ WebView 垫片：零重排 + 早退停表

`tools/patch.js`（构建时同步成 `app/src/main/assets/dsh-mobile.js`）三处改动：

| 项 | 改之前 | 改之后 |
| --- | --- | --- |
| 写读数 | `innerHTML` / 拼字符串 | **`textContent`**（零重排，不再解析 HTML） |
| 轮询 | 一直跑 | 连续 **3 秒**无变化就**早退停表** |
| 页面不可见 | 照旧跑 | `document.hidden` 守卫 —— 切后台/锁屏不空转 |

### ⑥ `dsh-phone` 插件自检改非阻塞异步

插件启动时的自检要写几个文件，原来是同步 `fs.writeFileSync` —— 它跑在 dsh 的启动主线程上，
每多几毫秒都直接算进"界面多久能出来"。

现在：`setImmediate` 让出当前 tick + `fs.promises` 异步写。自检结论的**语义完全不变**
（仍是"写完才算过"），只是不再占着启动那一刻的主线程。

同时**重建内置 `dsh-phone-1.0.5.tgz`**（判重用的是文件名，所以升级后会自动重装一次 ——
预期行为）。`dsh-phone-files-1.0.2.tgz` 一并按新脚本重打，体积与内容对齐。

### 怎么验证

1. 装上后第一次启动会**多花几秒**（tawcroot 自检 + 依赖重装成 hoisted），属正常；
2. `report.txt` 里应出现
   `· ✅ 运行方式：tawcroot（自检通过；无 ptrace，预期启动更快）`；
   失败则是 `⚠️ tawcroot 自检未通过（…）→ 本次改用 PRoot`，**之后不再重试**；
3. 看 `· [启动] 前置并行完成 Nms（…）` 与 `共享预算 30s` 这行 —— 超预算时它会点名卡住的组；
4. 看 `· [启动] 常驻服务：延后 8 秒` 与随后的 `启动常驻服务 [名称]: ok`；
5. **插件市场回归**：装一个纯 JS 插件，确认能装、能生效（这是每版必做的硬约束）。

---

## v0.4.21-fz1

（`versionCode 72 → 73`。**包名改为 `com.dsh.tdsh`**，项目迁入 `dsh-mobile` 仓库。）

### 为什么改

项目从 `Tdsh-DSH-Mobile-Android-NO-ROOT`（即将转为私密）迁到 `dsh-mobile`，
同时换一个干净的应用身份：`com.dshmobile.probe` → **`com.dsh.tdsh`**。

### ⚠️ 这是一次"换应用"，不是普通升级

| 项 | 影响 |
| --- | --- |
| 安装 | 新包名是**另一个应用**，可以和旧版并存；旧版不会被覆盖 |
| 数据 | **旧版的容器（约 150MB）、API Key、白名单、会话都不会跟过来** —— 新装是全新环境 |
| 签名 | 仍用同一把发布密钥；同包名的后续版本照旧可覆盖安装 |
| 权限 | `WRITE_SECURE_SETTINGS` 等一次性授权要**对新包名重新做一次**（`pm grant com.dsh.tdsh …`） |

想保留旧环境的话：先别卸载旧版，等新版把容器装好、确认可用之后再删。

### 怎么改的（可重复）

包名散落在 100+ 处（Java `package`/`import`、AIDL 的 `package` 声明与目录、
`AndroidManifest` 的组件名、`build.gradle` 的 `namespace`/`applicationId`、
`AGENTS.md` 里给 agent 看的 `pm grant` 命令、docs 里的 `run-as` 示例…），手改必漏。
所以做成脚本：

```bash
./tools/rename-package.sh com.dsh.tdsh com.example.newid
```

它会移动 Java/AIDL 目录、改写所有被 git 跟踪的文本文件、最后**自检残留**（有残留就报错退出）。
本次已用它把 88 个文件改完，并修掉了脚本第一版因文件名含中文而漏改的两处文档。

### 顺带

- `tools/rename-package.sh` 里的遍历改成 `git ls-files -z` + `read -d ''`，
  文件名含空格/中文也不会漏（第一版就是在这里漏了两个文档）。

---

## v0.4.20-fz1

（`versionCode 71 → 72`。按工作区里那个「合并 Termux」项目与 TAWC/dsh-go 的做法，
接上 **Termux 路线**：bionic 原生 node 直接跑 dsh。用户态未安装时安静回落 PRoot。）

### 参考项目给了什么，以及哪一步不能照抄

工作区 `dsh-mobile`（合并 Termux 版）已经把这条链路走通了，可直接借鉴：

| 借鉴点 | 说明 |
| --- | --- |
| 内置 bootstrap | 官方 `bootstrap-aarch64.zip`（30.7 MB）编进 `libtermux-bootstrap.so`，首次启动离线解压 |
| 装包前改写 | apt 的 `DPkg::Pre-Invoke` 钩子 → `dpkg-deb -R` 解包 → 改名/替换 → `dpkg-deb -b -Zgzip -z1` 重打包 |
| 重打包用 gzip -1 | 实测 48 MB 的 nodejs 包：`xz -6` **45.8 s** vs `gzip -1` **1.3 s**（35 倍） |
| 启停 | 后台跑脚本写阶段码，App 每 800 ms 轮询 token URL；后端已在跑就复用 |

**但它的关键技巧我们不能用**：它把包名定成 `com.dshapp`（**10 字节**），
与 `com.termux`（10 字节）等长，于是可以对 bootstrap 与每个 .deb 做**等长字节替换**。
本 App 的包名是 `com.dsh.tdsh`（**18 字节**），一变长就会破坏 ELF 的
`DT_RUNPATH` 与 bash 的编译期路径（`.rodata` 偏移）。

### 我们的接法：一个字节都不补丁，用 tawcroot 把前缀绑过来

```
tawcroot -r <空根> \
  -b files/probe/termux/usr : /data/data/com.termux/files/usr \
  -b files/probe/termux/home : /root \
  -b /system -b /dev -b /proc -b /sys -b /sdcard … \
  -- /bin/sh -c 'cd /sdcard/dsh && exec $PREFIX/bin/node …/dsh/lib/bin.js --profile web …'
```

于是 Termux 二进制里那些硬编码路径**天然全部指对地方**，连 shebang 都不用改；
顺带还解决了原生模式下 `link(2)` 被 SELinux 拒绝的问题
（dsh 的原子写与 pnpm 都依赖硬链接，tawcroot 自带模拟）。

代价：仍会经过 tawcroot 的 seccomp（只在命中前缀绑定的路径上，且是**进程内**处理，
比 ptrace 便宜一个量级）；单进程 → 与 tawcroot 同样的"没有隔离"取舍。

### 这一版落了什么

| 组件 | 状态 |
| --- | --- |
| `Env.RT_TERMUX` / `termuxCommand()`（tawcroot + 前缀绑定 + bionic node） | ✅ |
| `Env.termuxInstalled()`（只检查 `termux/usr/bin/node` 与 dsh 入口） | ✅ |
| `TermuxGate` 准入闸门（node/bash/dsh + 硬链接/符号链接/exec//proc//sdcard/pnpm） | ✅ |
| 设置项「Termux 原生运行时（实验）」+ 状态显示 | ✅ 默认关 |
| **用户态安装器**（下载 Termux 包并解包） | ⬜ 未做，见下 |

**为什么没把 30MB 用户态塞进 APK**：那是第三方 arm64 二进制，而我这边没有
arm64 真机可跑，无法验证。按本项目一贯的规矩（没验证的东西不随包发），
这一版只落"骨架 + 闸门 + 文档"，用户态由 `tools/termux/README.md` 里的手工路径验一次，
再决定是否做成"首次启动自动下载安装"。

### 怎么验

1. 按 `tools/termux/README.md` 把 `usr/` 放进 `files/probe/termux/`；
2. 设置 → 打开「Termux 原生运行时（实验）」→ 重启 App；
3. `report.txt` 会出现二者之一：
   - `· ✅ 运行方式：Termux 原生（bionic node，无 glibc/无 rootfs 翻译）`
   - `· ⚠️ Termux 原生运行时不可用（GATE_FAIL_xxx）→ 本次改用 PRoot`
4. 无论哪条，**功能都不受影响**（闸门不过就回落 PRoot）；
5. 插件市场回归：装一个纯 JS 插件确认能装能生效。

详见 `docs/termux-route.md`（含三条路线的代价对比与后续自动化计划）。

---

## v0.4.19-fz1

（`versionCode 70 → 71`。接上 **tawcroot** 运行时：把"每次 stat 都 ptrace 停一次"换成进程内 seccomp 模拟。
默认关闭，开了也要先过自检 —— **插件市场不受影响**是硬约束。）

### 为什么是 tawcroot

用户的真机 V8 profile 已经把结论钉死：dsh 冷启动 59 秒里 **86%** 是
`fstat/internalModuleStat/lstat/realpath`，`voluntary_ctxt_switches` 14 万次 ——
也就是 **PRoot 每次路径翻译都要停一次进程**。所以优化 JS 是白费力气。

[tawcroot](https://github.com/wmww/tawc) 是从零写的 fake chroot：**seccomp `RET_TRAP` +
进程内 `SIGSYS` 处理**（gVisor 的 "systrap" 思路），路径翻译、fake root、硬链接模拟
全在同一进程里完成，**没有 tracer、没有每次系统调用的上下文切换**。上游实测启动约快 3 倍。

### 与 PRoot 的差异（每一条都可能在"插件市场"上表现出来）

| 项 | PRoot | tawcroot | 我们的处理 |
| --- | --- | --- | --- |
| 调用形式 | `proot -r … -0 -w … --link2symlink --kill-on-exit -b …` | `tawcroot [-s] -r ROOTFS [-b SRC:DST[:ro]]… -- CMD` | 新增 `Env.tawcrootCommand()` 单独生成 |
| 假 root | `-0` | 总是伪装 uid 0 | 去掉 `-0` |
| 硬链接 | `--link2symlink`（符号链接冒充） | **原生模拟**（仓库在 `<rootfs>/../tawcroot`） | 去掉开关；**清空容器时连仓库一起删** |
| 工作目录 | `-w` | 没有该参数 | 用 `sh -c 'cd … && exec …'` 兜住 |
| 只读绑定 | 不支持 | `-b SRC:DST:ro` | token 目录改成只读绑定（更贴合本意） |
| 进程模型 | tracer + tracee | **单进程** + PDEATHSIG | `killStaleDsh` / `ProcLogic` 都加了 tawcroot 判据 |

### 硬约束：插件市场必须照常能用 → 准入闸门

打开开关后，**首次启动会先在容器里跑一遍自检**（`TawcrootGate`，结论按 versionCode 缓存）：

1. **硬链接**：`ln` 后能读、`st_nlink ≥ 2` —— dsh 的原子写与 pnpm 布局都靠它；
2. **符号链接**：`ln -s` + `readlink` —— pnpm 的 `node_modules` 就是链接树；
3. **execve**：`node -e 0`、`sh -c` —— 起 node / bash 工具 / npm；
4. **/proc**：`/proc/self/status` 可读；
5. **/sdcard 绑定**：可写可读 —— 工作区与「手机文件」插件；
6. **pnpm**：已装则必须能跑 —— 插件市场的前置条件。

**任一项不过 → 自动回落 PRoot**，并把原因写进设置页
（`加速启动（tawcroot）` 下面那行会显示"自检未通过：HARDLINK_NLINK"这种可读标记）。
也就是说：**最坏情况是"没变快"，而不是"插件市场坏了"。**

### 许可（GPLv3，已按你选的"随包分发"处理）

- 二进制随 APK：`app/src/main/assets/tawcroot`（116,672 字节，静态链接 aarch64，**未修改**）；
- SHA-256 与出处写进 `THIRD-PARTY.md` 的「4b. tawcroot」；
- 许可全文：`LICENSES/GPL-3.0.txt`；
- 对应源码：上游 `v6` tag，获取/校验脚本：`tools/tawcroot/fetch.sh`，构建与差异说明：`tools/tawcroot/README.md`；
- **不想承担 GPLv3 义务**：删掉 `assets/tawcroot` 即可，代码会自动退回 PRoot（不需要改任何 Java）。

### 已知边界（写清楚，免得当成 bug）

| 边界 | 说明 |
| --- | --- |
| 没有真正隔离 | 上游 README 明说单进程设计 **可被逃逸**。我们本来就是 `danger-full-access`，但插件市场装的第三方插件因此更容易越界 —— 这是用"启动速度"换的 |
| 容器不再"接管" | PDEATHSIG：App 进程一死容器立刻跟着死，所以 `复用正在运行的容器` 在 tawcroot 下不会命中（回落 PRoot 时会照旧命中） |
| Android 12+ 子进程限制 | 上游提示 phantom process killer 会限制并发子进程；重度并行任务可能失败，切回 PRoot 即可 |
| 首次启用多花几秒 | 自检本身要起一次容器；只在首次/升级后各一次 |

### 怎么验证

1. 设置 → 打开「加速启动（tawcroot）」→ 重启 App（或让容器重启）；
2. `report.txt` 里应出现 `· ✅ 运行方式：tawcroot（自检通过；无 ptrace，预期启动更快）`；
   失败则是 `⚠️ tawcroot 自检未通过（…）→ 本次改用 PRoot`；
3. 对比 `· [启动] dsh 计时：首行 Nms · 共 N 行` 这条 —— 它才是"把插件加载进来"的耗时；
4. **插件市场回归**：装一个插件（`dshmarket` 里随便挑个纯 JS 的），确认能装、能生效；
   装不上就把开关关掉，并把 `report.txt` 发出来。

---

## v0.4.18-fz1

（`versionCode 69 → 70`。**手机控制这条链路本来就与 proot 无关** —— 这一版把它从写死路径里解出来，为"原生 node 运行时"铺路。）

### 先回答一个问题：换运行时，还能控制手机吗

能，因为这条链路里 proot 只负责"跑 shell 命令"，与手机控制无关：

```
agent（模型）
  │  bash 工具里敲 `phone tap 500 1200`
  ▼
phone CLI          ← 纯 HTTP 客户端（一个几十行的 Node 脚本，任何 Node 都能跑）
  │  GET http://127.0.0.1:3099/…?token=…
  ▼
手机控制桥          ← App 进程里的 Java（ServerSocket），**白名单在这里强制**
  │
  ├─ 无障碍服务（DshAccessibilityService）
  ├─ Shizuku / 直接命令后端
  └─ 截图、UI 树、按键、注入文字…
```

也就是说：真正的权限与能力全在 **Java 侧**（无障碍 / Shizuku / 白名单），
CLI 与插件只是"发 HTTP 请求"。所以就算 node 不再穿 proot，控制手机**一行逻辑都不用改**。

**唯一曾经写死的三处**，这一版全部改成"环境变量优先、老路径兜底"：

| 项 | 改之前 | 改之后 |
| --- | --- | --- |
| `phone` CLI 的 shebang | `#!/opt/node-v22.23.2-linux-arm64/bin/node`（写死容器里的 node） | `#!/usr/bin/env node`（哪个 node 都行） |
| 控制桥端口 | 硬编码 `3099`（CLI 与插件各写一份） | `DSH_PHONE_PORT`（默认 3099） |
| token 位置 | 硬编码 `/run/dsh-phone/token`（只在 proot 里有这个挂载点） | `DSH_PHONE_TOKEN` / `DSH_PHONE_RUN` 优先，再退回 `/run/dsh-phone` 与 `/sdcard/dsh/.phone-token` |

App 侧同时：

- 起容器时显式注入 `DSH_PHONE_RUN=/run/dsh-phone`、`DSH_PHONE_PORT=3099`（容器命令是 `env -i`，必须显式给）；
- **额外预置一份** `files/probe/native/bin/phone` —— 将来"node 原生跑"时把它放进 PATH 即可，
  不用再回来改安装逻辑；它的 token 直接读 App 私有目录，比绑进容器更简单也更安全。

### 插件更新：`dsh-phone` 1.0.4 → 1.0.5

插件里的端口/token 同样改成环境变量优先（两种运行时共用一份代码）。
因为判重用的是**文件名**，升级后会自动重装一次自带插件 —— 这是预期行为。

### 换成原生运行时之后，还需要处理的点（提前记下来）

| 项 | 说明 |
| --- | --- |
| `bash` 工具 | agent 跑 shell 命令仍要走容器（`proot … /bin/bash -lc`），包一层 wrapper 即可；每条命令多约 45ms，但命令次数少，不是瓶颈 |
| 路径差异 | 原生下 `/sdcard` 直接可访问（更好），`/root` 不存在 → HOME 指向 App 私有目录，profile 要迁移一次 |
| 虚拟屏 token | `VScreen` 现在写容器里的 `/run/dsh-vsd/token`，原生运行时同样要改成私有目录（同一套改法） |
| 插件市场 | 原生 npm/pnpm 可用；纯 JS 插件没问题，**带 node-gyp 原生编译的会失败** |

---

## v0.4.17-fz1

（`versionCode 68 → 69`。**修 0.4.16 引入的启动变慢** —— 是我把诊断放错了地方。）

### 用户反馈

> 更改后反而用时多了几秒。

对，而且这是我自己造成的：0.4.16 加的两个"诊断"都放在了**最不该放的位置**。

| 诊断 | 0.4.16 里跑在哪 | 后果 |
| --- | --- | --- |
| `logDshStateSizes()`（遍历 `.dsh/sessions` 等，上限 2 万文件） | **起容器之前**的关键路径上 | 每次启动都先付一遍遍历成本 |
| `measureLayoutOnce()`（遍历 1.2 万个依赖文件数符号链接） | 容器就绪**当刻**就在后台线程开跑 | 正撞上 WebView 加载 DSH 前端（长对话要 7~8 秒）最吃 CPU/IO 的时候 |
| `probeContainerBaselineOnce()`（在容器里跑一次 `node -e '0'`） | 同上 | **等于每启动一次就多背一次容器启动** |

也就是说：诊断本身没错，错在"它们和用户的启动抢资源"。

### 修法

| 项 | 改之前 | 改之后 |
| --- | --- | --- |
| 状态目录遍历 | 起容器**之前**同步路径 | 移出关键路径 |
| 三个诊断的时机 | 就绪即跑 | **就绪后 40 秒**、后台线程、`THREAD_PRIORITY_BACKGROUND` |
| 容器基线（要起 proot+node） | 每次启动自动跑一次 | **只在用户点「🧪 启动诊断」时跑** |
| 遍历上限 | 状态 2 万文件 / 布局 4 万文件 | 状态 3000 / 布局 6000（够用且快） |

### 设置里新增「🧪 启动诊断」

点了才会跑（约 1 分钟）：布局画像 + 状态目录体积 + 容器基线，
结果写进日志，再点「📋 复制启动日志」就能一次带走。
**它不在任何自动化路径上** —— 想诊断的时候点它，平时启动一点负担都没有。

### 一句话总结这条教训

> **诊断不能待在用户的关键路径上，也不能和"首屏加载"抢资源。**
> 0.4.16 之前 App 侧只占 3 秒，而这两个诊断把那 3 秒和页面的 8 秒都拖长了。

---

## v0.4.16-fz1

（`versionCode 67 → 68`。依据是用户自己做的 V8 profile —— 结论比我们之前的推断硬得多。）

### 真机 profile 说了什么

用户在隔离 `DSH_HOME` 里跑了影子实例，拿到 V8 CPU profile（窗口 64.4s，
采样本身有开销，所以只看占比）：

| self time | 占比 | 位置 |
| --- | --- | --- |
| fstat | 28.4% | 路径探测 |
| internalModuleStat | 23.8% | 路径探测 |
| lstat | 12.6% | **符号链接** |
| realpath | 4.6% | **符号链接** |
| open / existsSync / stat / close | 约 8.6% | 路径探测 |
| readFileUtf8 | 3.0% | 真的读文件 |
| compileSourceTextModule | 3.1% | V8 编译 |
| **`@deepseek-ai/dsh` 业务代码** | **5.3%** | — |

配套指标：`voluntary_ctxt_switches: 140648`（46 秒 14 万次主动上下文切换）、
`rchar 70MB / syscr 13772`、`utime 12.8s + stime 7.5s = 20.3s`（wall 42s，
差的那 20 秒就是 syscall 往返）。

**一句话**：proot 用 ptrace 拦每个路径类系统调用做翻译，每次 `stat` 都要让进程停一下；
而 Node 解析一个模块要试十几个候选路径，dsh 内核包里有 12,360 个 JS 文件。
**86% 的时间花在路径探测上，业务逻辑只占 5.3%，网络一条都没有。**

这同时解释了两件事：

- 摘掉 `dshmarket`（52 个 JS / 5.4 MB）确实从 76 → 59 秒：少了一串 stat 链，**线性收益**；
- 之前试的 `NODE_COMPILE_CACHE` 彻底无效：**proot 下缓存目录 7KB / 0 个文件**，
  等于没开。这条路可以从"待试"里划掉了。

### 本版做的两件事（都直接对着 profile 里的那 41.2%）

**① 依赖布局诊断**（每版本测一次，走 App 自己的文件 API，不穿 proot）：

```
· [布局] 依赖文件 12360 个 · 符号链接 501 个 · 合计 xxx MB（profile a/b，全局 c/d）
```

这一个数字决定两件事：`lstat + realpath` 那 17.2% 值不值得治（有链接就有），
以及扁平化（hoisted）能省多少。

**② 零符号链接时自动启用 `--preserve-symlinks`**

`lstat + realpath` 合计 17.2%，**专门**来自符号链接（Node 每 import 一次就要
lstat + realpath 一次）。当依赖目录里一个链接都没有时，`realpath(p) === p`，
这个开关不改变任何解析结果，只让 Node 跳过 realpath —— 纯收益。

反过来：**只要有符号链接就绝不加**（`--preserve-symlinks` 会让同一个包经两条
路径解析成两个实例，pnpm 布局下是已知的坑）。也刻意不加 `--preserve-symlinks-main`：
容器里的 `/opt/node-…/bin/dsh` 本身就是指向 bin.js 的链接，加了入口目录会被当成 `bin/`。

> 也就是说：这个开关是给"已经扁平化"或"本来就是 npm 扁平装"的环境自动生效的。
> 你现在 501 个链接，它不会开 —— 日志里会明确写"有 501 个符号链接 → 暂不启用"。

### 关于"再压下去"

按这份 profile，App 侧已经没什么可做了（App 自己只占启动的 3 秒，容器里我们
一行代码都不执行）。剩下的都是**容器布局与 proot 之间的结构性成本**：

| 手段 | 预计 | 说明 |
| --- | --- | --- |
| 摘不用的 bundle | 线性，每摘一个几秒 | `dsh-free-search`、`better-dsh-session-deletetool` 等 |
| `node-linker=hoisted`（501 链接 → 0） | 5~10 秒 | 要重装依赖；本版的诊断会验证链接数是否真的归零 |
| dsh 升到 0.2.2-rc.3 | 未知 | `--dump-config` 已只占 849ms，主要看有无更省的解析实现 |
| 干掉 ptrace（bionic 版 node 直跑） | 可能是数量级 | 结构性改造：容器只留 shell 工具，node 不穿 proot。风险大，另立项 |

---

## v0.4.15-fz1

（`versionCode 66 → 67`。三件事：长对话卡顿、通知栏去掉 Key 提示、启动不再弹框。）

### ① 长对话严重卡顿

**根因有两层**：

1. **DSH 的会话页没有虚拟列表** —— 所有消息都留在 DOM 里。几百上千条之后，
   屏幕外那些根本看不见的消息**也在参与样式计算与布局**，滚动/流式输出时越来越卡；
2. 我们注入的补丁里有几处 **O(n) 的周期扫描**，短对话无所谓，长对话里成了固定开销。

**改法**：

| 项 | 改之前 | 改之后 |
| --- | --- | --- |
| 屏幕外消息 | 参与排版/绘制 | 加 `content-visibility:auto` + `contain-intrinsic-size:auto 120px`，**跳过渲染** |
| 白屏探测（每 5 秒） | `body.textContent.length` —— 长对话里等于每 5 秒把几 MB 正文**拼一遍字符串** | 读"最后一次 DOM 变动时间戳"（O(1)）；只有页面**安静下来**时才量一次正文，且一分钟内复用 |
| MutationObserver 每批处理 | 最多 160 条，且每条都跑 `closest()` | 最多 60 条；只有 `characterData` 才做 `closest`（判断是否在输入框打字） |
| 侧边栏定位（每 2 秒） | `querySelector('[class*="sidebarCol"]')` —— **属性子串全文档扫描** | 缓存元素，只有被 React 重建时才重新找 |
| 工作区改名兜底（每 5 秒） | 每 5 秒跑几个属性子串选择器 | 20 秒一次（真正的改名由 observer 在**变动当帧**完成） |

**"列表容器"是怎么认的**（不写死 DSH 类名，换版本也不会失效）：三个条件同时成立才认领 ——
子节点 ≥ 40、确实是滚动容器、前几个子节点类名一致（是"同类项目的列表"），
取"节点数 × 可视高度"最大的那个。认错了的后果只是少优化一个容器，**不改动任何节点**。

**退路**：设置里新增「长对话渲染优化」开关（默认开）。极少数机型若出现滚动位置跳动，
关掉它刷新页面即可恢复。

### ② 通知栏不再挂「未设置 API Key」

常驻通知从 `运行中（未设置 API Key）` 改成 `运行中`。

用中转站/自定义提供方的人本来就不需要填官方 Key —— 而那条通知天天提醒一件
**不需要处理**的事，还占着一行位置。Key 状态仍可在「设置」看到，也仍然写进 `report.txt`。

### ③ 不再每次启动弹设置框

原来的行为：只要没填 Key，**每次启动**都会在容器就绪后 600ms 自动弹出「设置」对话框，
用户每次打开 App 都被挡一下。

现在：**一次都不弹**；只在**第一次**（用 prefs 记一笔）往日志区写一行提示，
之后完全静默。需要填 Key 的人点右上角「设置」即可（入口一直都在）。

---

## v0.4.14-fz1

（`versionCode 65 → 66`。）

### 实测数据：App 侧 3 秒，容器里 73 秒

用户（vivo V2464A / Android 16）打点：

```
+201ms   开始初始化（首次启动）
+208ms   onCreate 结束（界面已可见，冷启动）
+372ms   WebView 页面加载完成
+3251ms  开始启动 dsh web（Phase 2 前台服务）
+76688ms awaitUrl 拿到地址（自等待起 73435ms）   ← 73.4 秒都在这里
+76692ms dsh web 就绪
+84688ms WebView 页面加载完成
启动总耗时：76 秒
```

结论很明确：**App 侧只花 3 秒（还是升级后的一次性自检），73 秒全在容器里**
—— `proot → node → dsh → 加载插件` 这一段。而作者机上的基线是 10 秒，
这台机器慢了 7 倍，所以这一版做两件事：**能省的就省掉，剩下的必须能量清楚**。

### ① 容器还活着就直接接管（省掉整次 73 秒）

App 进程被系统回收时，容器里的 `proot`/`node` 经常**还活着**（独立进程，
启动代价已经付过）。而老逻辑一上来就 `killStaleDsh()` 把它杀掉、再从零起一份 ——
白扔 73 秒。

现在：

- dsh 就绪时把**带 token 的 URL** 落到 `running.url`；
- 下次启动先按它发一个本地 `GET`（**不穿 proot**，几百微秒）：
  回 200/302/303 就说明"dsh 活着、token 有效" → 直接接管，界面秒进；
- 判据用 HTTP+token 而不是 pid：pid 会被复用，而**只有我们的 dsh 知道那串 token**；
- 复用的容器每 30 秒再探一次，死了就自动回到正常启动路径；
- 探测失败就删记录、照常冷启动 —— 复用是纯优化，不影响正确性。

> 前提是"容器没被一起收掉"。如果日志里看到 `复用正在运行的容器`，
> 说明这条命中了；如果每次都是冷启动，说明系统把 proot/node 也一起清了
> （那就只能靠"别让它冷启动"）。

### ② 把 73 秒拆开：三条新诊断

| 日志行 | 回答什么问题 |
| --- | --- |
| `dsh 首行输出 Nms` | 容器+node 起来能说话要多久（proot/存储/CPU 有多慢） |
| `dsh 静默 Ns（上一行: …）` | 中间是否有**一次长时间阻塞**，以及卡在哪一行之后 |
| `dsh 计时：首行 … · 共 N 行 · 最大静默 …` | 一句话汇总：是一路慢，还是卡在某一处 |
| `[状态] sessions: N 个文件 / M MB` 等 | dsh 的状态目录有多大（会话/归档/缓存几万个文件会拖慢启动） |
| `[诊断] 容器基线：bash + node 冷启动 Nms` | **一次性**测最基础的 node 启动：>8 秒 = 这台机器的容器本身就慢 |

有了这几个数，下次就能直接判断：

- `dsh 首行输出` 就很大（>10 秒）→ **容器/机器慢**，App 侧已无可优化空间，
  只能靠复用容器或换设备；
- 首行很快、但某处 `静默 40s` → 是 dsh 的某个插件/步骤在等（那一段的上一行会点名）；
- `[状态]` 里文件数上万 → 在 App 里「设置 → 删除历史对话（含已归档）」就能明显变快。

### 顺带

`Env.isSymlink` 从 `private` 改为包级可见，供诊断遍历时跳过符号链接（避免顺着
会话目录里的链接爬到 `/sdcard` 去数几万个无关文件）。

---

## v0.4.13-fz1

（`versionCode 64 → 65`。修「首次初始化被打断，于是**每次启动都从头重来**」。）

### 用户日志说明了什么

真机日志（vivo V2464A / Android 16）里同时出现**两轮**初始化：

```
⏱ TIMING +4745ms  开始初始化（首次启动）
... TEST 1~6 全 PASS ...
  下载 rootfs（源 1/4）: https://mirrors.aliyun.com/...

  ⏱ TIMING +222ms  开始初始化（首次启动）      ← 新进程，T0 归零
... TEST 1 又重新跑一遍 ...
```

也就是说：第一轮**正在下载 rootfs 时进程被系统清掉**，用户再点开，第二轮又从 TEST 1 开始。
而原来的下载只要中断就**删掉半截文件、下次从 0 重来** —— 在慢网络 + 国产 ROM 后台管理下，
这等于永远装不完。用户说的"每次启动至少要一分钟"，其实是"每次都在重新装一遍，且永远装不完"。

两处根因，都已修：

### ① 初始化期间**没有任何前台服务** → 进程只是普通后台应用

首次安装要在前台跑几分钟（下载约 150MB + 解包 + npm），而这段时间原来**没有前台服务**，
`FLAG_KEEP_SCREEN_ON` 只在界面可见时有用；用户一切走/锁屏，vivo 直接把进程清掉。

现在 `startProvisioning()` 一开始就：

- **起前台服务**（通知栏显示"正在准备运行环境 · 45% · 下载 13/29 MB（锁屏也会继续）"）——
  进程被提到前台优先级，系统不再随手回收；
- **持一把 `PARTIAL_WAKE_LOCK`**（带 30 分钟超时兜底）—— 前台服务只解决优先级，
  不解决锁屏后 CPU/网络休眠；下载动辄几分钟，用户锁屏是常态。
  初始化结束立刻释放。

> 服务里用一个**独立的阶段标志**（`MainActivity.isInstalling()`）判断要不要让路：
> 初始化的最后一步"起 dsh web"正需要服务去起容器，只看"是否在初始化"会互相等到超时。

### ② 下载不支持续传 → 一断就白下

`download()` 现在带 `Range` 断头续传：

| 情况 | 以前 | 现在 |
| --- | --- | --- |
| 下到 20MB 进程被杀 / 断网 | 删掉 `.part`，下次从 0 | **保留，下次从 20MB 接着下** |
| 换镜像 | — | 按 `.part.meta` 里的源名**主动丢弃**，绝不把两个镜像拼成坏包 |
| 服务端文件变了 | 无感知 | `.meta` 记着总大小，对不上就重来 |
| 服务端不支持 Range（回 200） | — | 自动退回"从头写"，不影响正确性 |
| 收到的比声明的还多 | — | 判定脏数据，当场丢弃 |

Node 归档的下载、以及首次安装时"后台预取 Node"那条路，用的是同一个函数，一并受益。

### 顺带修掉的两个诊断问题

- **TIMING 出现时间倒流**（日志里 `+4745ms` 后面跟着 `+222ms`）：基准原来用
  `System.currentTimeMillis()`，而开机后不久系统会用 NTP 校时、把墙钟往前拨。
  改用 `SystemClock.uptimeMillis()`（单调），启动耗时才是可信的。
- 通知栏现在能看到真实进度（百分比 + 已下/总 MB + 当前步骤），锁屏也不影响。

### 装上这一版之后怎么确认

首次安装时：通知栏应出现"正在准备运行环境 · N%"，**锁屏也不会停**；
`report.txt` 里如果看到 `断点续传：从 N MB 处继续`，说明上一次的进度被接上了。

---

## v0.4.12-fz1

（`versionCode 63 → 64`。修一个**启动被网络拖住**的问题。）

### 修「每次启动至少一分钟」：pnpm 安装被挪出启动路径

**现象**：用户实测每次启动都要一分钟以上，而设计值是 8~12 秒。

**根因**：`Env.ensurePnpm()` 在 pnpm 缺失时会在容器里跑 `npm i -g pnpm` ——
一次真实下载，超时上限 **240 秒**。而它被**同步**放在"起 dsh 之前"：

```
startDsh() → 前置并行 → ensurePnpm()  ← 卡在这里等网络
           → 起 dsh 进程 → 等 URL → 界面
```

网络慢、或连不上 npm registry 的机器上，每次启动都要先等它失败；
更糟的是**装不上就下次还试** —— 于是"每次启动至少一分钟"，而且永远好不了。

**修法**：

| 项 | 改之前 | 改之后 |
| --- | --- | --- |
| pnpm 安装时机 | 起 dsh **之前**（阻塞） | dsh 起来**之后**（后台线程） |
| 失败重试 | 每次启动都试 | 退避 **6 小时** |
| 已装好时 | 一次文件检查 | 一次文件检查（连线程都不起） |
| 前置并行等待上限 | 120 秒 | **30 秒** |

pnpm 只被「插件市场」用到（`dsh plugin add` 内部转发给它），和"界面能不能用"无关 ——
所以它晚几十秒没有任何影响。**代价**：首次启动后的一小段时间里，
插件市场可能提示不可用，装好后自动可用；其它功能完全不受影响。

### 顺带：让"启动慢"这件事以后能一眼定位

- `report.txt` 新增一行 **`⏱ 启动总耗时（进程启动 → dsh 就绪）：N 秒`**
  （基准用 `Process.getStartUptimeMillis()`，也就是用户点图标那一刻，不是类加载）；
- 设置里新增 **「📋 复制启动日志（排查启动慢）」** —— 原来"复制日志"只在
  **失败面板**里，而启动慢的时候界面是正常的，用户根本找不到那个按钮；
- 前置四组并行、pnpm、拉起 dsh 进程、dsh 就绪，每一段都有毫秒数写进日志。

> 如果更新后仍然慢，请点「设置 → 📋 复制启动日志」把内容发出来。
> 里面这几行能直接指出时间花在哪：
> `前置并行完成 Nms（proot … · 手机桥 … · 插件 … · 挂载点 …）`、
> `拉起 dsh 进程 Nms`、`dsh 就绪`、`启动总耗时 N 秒`。

---

## v0.4.11-fz1

（`versionCode 62 → 63`。**这一版只改启动路径，不动任何功能行为**。）

主题：**启动速度**。先说结论，再交代每一项的依据和实测数据。

| 场景 | 改之前 | 改之后 | 省下 |
| --- | --- | --- | --- |
| **热启动**（划掉任务再点开 / 系统重建界面 / 从别的 App 切回后重建） | 约 **4.1~4.4 秒** | 约 **0.6~0.8 秒** | **≈3.5 秒** |
| 冷启动（容器要从头拉起） | 约 10.1~11.5 秒 | 约 **8.3~9.7 秒** | ≈1.7~1.8 秒 |
| 首次安装（rootfs + Node 下载） | 两段下载串行 | 两段并行 | 一次完整下载的时间 |
| 冷启动期间的 CPU 占用 | 开屏 60fps 全屏重绘 8~12 秒 | 分镜播完即停心跳 | 一个持续重绘线程 |

> 数字的来源见下面每一条。**热启动那一行是这次的主要收益** ——
> 冷启动的大头（`dsh web` 自己起 node、加载几百个插件）在 App 这一侧改不动，
> 详见最后一节「没做（以及为什么）」。

### ① 热启动不再硬等 3.4 秒开屏（主要收益）

原先不管什么情况，开屏都至少显示 3.4 秒（播完"点→线→面"分镜）+ 0.76 秒收尾倒放。
它存在的理由本来是**陪用户等容器启动**（8~12 秒）—— 那种情况下它一分钱不浪费。

但"容器其实早就在跑"的启动方式很常见：前台服务还活着、`DshService.getUrl()` 已经有值，
页面 0.3~0.5 秒就能画出来。此时那 3.4 + 0.76 秒就是**纯等待**：

- 划掉最近任务再点开（前台服务会活下来，容器不会重启）；
- 系统回收 Activity 后重建；
- 从别的 App 切回来后界面被重建。

现在的判据是一行静态字段读取（`DshService.getUrl() != null`）：
热启动只留 `WARM_SPLASH_MIN_MS = 200ms`（盖住首帧、不闪黑屏），
并且**跳过收尾倒放**（没有等待就没有要收的尾），用 260ms 淡出接棒。

> 冷启动不受影响：分镜照旧完整播完。只改了"开屏最短时长"和"要不要播收尾"两处，
> 见 `MainActivity.splashMinMs / WARM_SPLASH_MIN_MS / WARM_READY_HOLD_MS`。

### ② 等容器地址的轮询：1 秒 → 100 毫秒

`awaitUrl()` 以前每秒看一眼"前台服务有没有解析出地址"。地址在第 10.11 秒就绪、
界面却要到第 11.0 秒才开始加载 —— 平均白等 0.5 秒、最坏 1 秒，全算在用户头上。

现在 100ms 一轮（循环体只是读一个 volatile 字段），同时把"20 圈 = 20 秒"的超时判据
改成按**时间**算，并把界面读数节流在 500ms（`AWAIT_UI_TICK_MS`）——
轮询变密不会让状态栏变成高频重排。

### ③ 前台服务的启动前置工作改成并行

`startDsh()` 里那几件事（解 proot 和两个 .so、装 phone CLI / AGENTS.md、摘桌宠、
装自带插件、mkdir 共享存储）**互不依赖**，原来是串着做的，每一件都要碰手机存储。
现在分成四组并行，全部 join 完才起容器（"起 dsh 前一切就绪"这个前提没变）：

| 组 | 内容 | 为什么不能拆更细 |
| --- | --- | --- |
| A | `prepareProot` | 起容器、装 pnpm 都要它 |
| B | 手机控制桥 + phone CLI / AGENTS.md | 独立的资产拷贝 |
| C | 摘桌宠 + 装自带插件 | **两者都改同一个 package.json**，必须串行 |
| D | 挂载点 / 工作区 | 独立 |

每一组的耗时都会写进 `report.txt`：
`· [启动] 前置并行完成 XXms（proot 8 · 手机桥 21 · 插件 15 · 挂载点 30，最慢的一组算总耗时）`。

### ④ 首次安装：rootfs 与 Node 并行下载

原来 TEST 7 下 rootfs（约 30MB）并解压完，TEST 8 才开始下 Node（约 50MB）——
一次安装里两段下载串着等。它们互不依赖，现在 rootfs 一开始下，Node 就在后台线程下：

- 预取落到 `NODE_DIR.prefetch`（**永不与主流程写同一个文件**，主流程完成后 rename 接管）；
- 主流程最多等它 20 秒，等不到就放弃、自己下（首次安装绝不能被后台任务卡住）；
- 预取失败只写日志，不改变主流程判定（主流程本来就有多源重试）。

### ⑤ 开屏：去掉旋转的立方体，等待期彻底停掉 60fps 心跳

按用户要求去掉开屏上那颗"一直在转的线框立方体"。它本来是等待期唯一的动效，
去掉之后画面在分镜播完（1.65 秒）后就**完全静止** —— 于是：

- 分镜播完立刻 `cancelTicker()`，等待期不再请求任何一帧；
- 画面更新改为"进度变了才画"（`setProgress()` 自己 invalidate，实测 500ms 一次）；
- 收尾倒放开始时再 `startTicker()` 恢复逐帧（那 1.15 秒仍是 60fps）。

意义不只是省电：容器启动那 8~12 秒正是 node 加载几百个插件最吃 CPU 的时候，
以前开屏在跟它抢同一个 CPU/GPU。

### ⑥ 新增 GitHub 编译工作流（不需要任何 secret）

`.github/workflows/build.yml`：push 到 `main` 或 `perf/**`、或手动触发，都会编出
**可安装的 debug APK** 并作为 artifact 上传（debug 包由 AGP 自动生成的 debug keystore 签名）。
有 `DSH_KEYSTORE_B64` secret 时顺带再出一个签名 release 包并独立验签。

这样"改完能不能编过"不必依赖本地环境；`release.yml`（打 tag 发版）保持原样不动。

### ⑦ 冷启动"最后一公里"：就绪后还要干等的那 1.65 秒

冷启动的最后一段一直被忽略：服务就绪 → 页面加载完（约 0.4 秒）→ **揭幕**。
而揭幕要求"收尾倒放播完"，于是：

| 段 | 改之前 | 改之后 |
| --- | --- | --- |
| 就绪后先停一下（给"100% 已就绪"读数看） | 500ms | **120ms** |
| 收尾倒放（此时页面**已经画好了**，倒放遮的是一个完成品） | 1150ms | **600ms** |

两处合计省 **≈0.9 秒**。它们不影响分镜（"点→线→面"仍是 1.65 秒完整播放），
只砍掉"页面早就能用了、动画还在前面挡着"的那一段。

### ⑧ 容器提前到 Application 里启动

原来容器要等 `MainActivity.onCreate` 把整套界面搭完（真机 100~300ms），
再由初始化线程 `startWebAndWait() → startDshService()` 拉起来。
现在 `DshApp.onCreate`（进程起来后的第一站）就把前台服务叫起来 ——
容器 boot 是本 App 启动耗时的主体（8~9 秒），让它早开始 100~300ms，
用户就早 100~300ms 看到界面。

只改"什么时候开始"，不改"怎么开始"：服务本身幂等（`isAlive()` 门槛），
Activity 后面照旧调用 `startDshService()`，不会起第二个容器。
容器没装好时这里**什么都不做**（首次安装仍由初始化流程负责），
异常全部吞掉（这里在最前面，抛出去就是启动崩溃）。

### 没做（以及为什么）—— 免得下次再走一遍

冷启动那 10 秒里，App 自己只占 0.1~0.3 秒，剩下全在容器里：`dsh web` 起 node、
加载几百个 JS 模块。下面这些都**实测过**，但**没有采用**：

| 试过的方案 | 结论 |
| --- | --- |
| `NODE_COMPILE_CACHE`（V8 字节码缓存） | dsh 是纯 ESM，**Node 22 的编译缓存只覆盖 CJS**：实测缓存目录只有 8K、启动时间无变化 |
| `--max-semi-space-size=32` / `--v8-pool-size=1` 等 GC / 线程调参 | 5 次取中位数：基线 2902ms，semi32 **更慢**（3269ms），pool1 无差别 → 不加 |
| 升级 Node 到 24+（ESM 编译缓存） | 会换 ABI，容器里已装的 native 依赖要全部重装，且无法在没有真机的情况下验证 → 不做 |
| 预读 node_modules 给 page cache 预热 | 省的是磁盘读，而真正的大头是 proot 对每个系统调用的拦截；抵消后收益不明 → 不做 |
| 复用"还在跑的容器"以跳过重启 | Android 的 LMK 会把同 oom_score_adj 的 proot/node 一起收掉，实际几乎没有命中场景 → 不做 |
| **开机自启/开机预热容器**（把冷启动整体挪到开机后） | 实现过（`BOOT_COMPLETED` 里起前台服务，能把 11 秒变 0.7 秒），但**用户明确要求不要开机自启动** → 已撤除，不留权限、不留 receiver |
| `--preserve-symlinks` 减少 realpath 系统调用 | dsh 的 profile 依赖 pnpm 风格的符号链接布局，改这个有解析错乱风险 → 不做 |

### 怎么验证这次的改动

启动后看 App 私有目录里的 `report.txt`（`adb exec-out run-as com.dsh.tdsh cat files/probe/report.txt`），
里面现在会多出这几行：

```
⏱ TIMING +Nms  onCreate：热启动（容器已在跑）      ← 热/冷一目了然
⏱ TIMING +Nms  awaitUrl 拿到地址（自等待起 Nms）   ← 轮询浪费了多少时间
  · [启动] 前置并行完成 Nms（proot … · 手机桥 … · 插件 … · 挂载点 …）
  · [启动] pnpm 检查 Nms
  · [启动] 拉起 dsh 进程 Nms
⏱ TIMING +Nms  WebView 页面加载完成
```

热启动应该看到 `onCreate：热启动` 且 `awaitUrl 拿到地址` 只有个位数毫秒。

---

## v0.4.9-fz1

（`versionCode 60 → 61`，与 v0.4.8-fz1 **同签名，可直接覆盖安装**，不清数据。）

### 桌面图标换成黑色鲸鱼

原来的图标是 DeepSeek 的**蓝色**鲸鱼（主体约 `#4060D0`、腹部与眼睛白色、鳍亮蓝）。
本次把形状**原样保留**，只重绘颜色：

| 资源 | 处理 |
| --- | --- |
| `mipmap-*/ic_launcher_foreground.png` | 用原 alpha 通道重绘为**纯黑剪影**（抗锯齿边缘一并保留，所以小尺寸下不糊） |
| `mipmap-*/ic_launcher_foreground_light.png`（新增） | 同一 alpha 的**白色剪影**，供深色背景使用 |
| `mipmap-*/ic_launcher.png`、`ic_launcher_round.png` | 蓝色系像素 → 黑（保留白色腹部高光），给 API&lt;26 与不支持自适应图标的启动器 |

**为什么还要一套白色剪影**：八套配色共用同一个前景图。全黑的鲸鱼放在
`ink`（`#1C1C1E`）、`navy`（`#1A237E`）、`forest`（`#2E7D5B`）这三套深底上等于看不见。
所以 `forest` / `navy` / `ink` 三套改指向 `ic_launcher_foreground_light`，
浅色五套（`white` / `sky` / `mint` / `lilac` / `peach`）继续用黑色鲸鱼。

默认配色仍是 `white`（白底 + 黑鲸鱼）—— 也就是装上看到的那只。

---

## v0.4.8-fz1

> 这是从上游 `Tongyu3/Tdsh-DSH-Mobile-Android-NO-ROOT` v0.4.7 派生的**独立构建分支**。
> 目的只有一个：**让仓库能真正从源码构建出 APK，并补上几处安全设置**。
> `versionCode 59 → 60`。**签名密钥与上游不同**，因此：

- 与上游 APK **不能互相覆盖安装**（签名不一致，系统会拒绝）；
- 装本版前需先卸载上游版 —— 会清掉容器（约 100MB 的 Ubuntu + Node + DSH）、API Key 与白名单；
- 本版后续升级（同为 `fz` 签名）可正常覆盖。

### A. 修好"仓库编不出来"（上游的构建阻断项）

上游源码快照缺少若干**构建必需**的文件，`./gradlew assembleRelease` 必然失败。本分支补齐：

| 缺什么 | 后果 | 本分支的处理 |
| --- | --- | --- |
| `res/xml/method.xml` | aapt2 报 `@xml/method` 不存在，直接 BUILD FAILED | 按标准 IME 声明补上（单 keyboard subtype） |
| `res/xml/file_paths.xml` | 同上，`@xml/file_paths` 悬空 | 补上 root/external/external-files/files/cache 五条路径 |
| `R.color.icon_bg_*` / `icon_accent_*`（8 组） | `IconSwitcher` 引用不到符号，javac 失败 | 在 `values/ic_launcher_background.xml` 定义 16 个颜色 |
| 8 套配色的 mipmap 图标 | manifest 的 `@mipmap/ic_launcher_{white,sky,…}` 找不到 | 仓库根目录其实有一份 `res/`，移进 `app/src/main/res/` |
| `drawable/ic_whale_mark`、`ball_s01..s09` | `TdshSplashView:595` 引用 `R.drawable.ic_whale_mark`，javac 失败；表情贴纸运行时缺失 | 从官方 v0.4.7 APK 内**原样提取**（作者未提交进 git） |
| `OverlayService.java` | manifest 声明了 `.OverlayService` 但类不存在，运行期 `ClassNotFoundException` | 从 manifest 移除该死声明（该服务在 0.4.7 已无入口） |
| `enableV1Signing true` 不生效 | 产物只有 v2/v3，老安装器报"解析包错误" | 补 `v1SigningEnabled true`，实测 v1/v2/v3 三方案齐全 |

**uu 投稿图标（30 个）本次移除**：它们的原图从未随仓库发布，且属于群友投稿素材。
`IconUu01..30` 的 activity-alias 与 `IconSwitcher` 里的 30 条记录一并删除，
只保留 8 套内置配色。要恢复的话：把图放进 `tools/usericons-raw/`，跑
`tools/make-user-icons.ps1`，再按 README 把 alias 加回 manifest。

### B. 安全加固

| 项 | 改动 | 原因 |
| --- | --- | --- |
| 特权命令默认开关 | `PhoneBridge.allowPrivSh` 默认值 `true → false` | 原来装上就带着"以 shell 身份执行任意命令"的能力，用户不去关就一直开着 |
| `DUMP` 权限 | `<uses-permission android:name="android.permission.DUMP" tools:node="remove"/>` | 由 `androidx.profileinstaller` merge 进来，普通应用拿不到，纯权限噪音 |
| 明文流量 | 用 `networkSecurityConfig` 只放行 `127.0.0.1` / `localhost` | 原来是全局 `usesCleartextTraffic="true"`，任何误跳转都能降级到 HTTP |
| 版本号 | `versionCode 60` / `versionName 0.4.8-fz1` | 与上游区分，避免误判"可覆盖安装" |

**未改动的高风险设计**（改动会触及容器启动流程，无法在没有真机的情况下验证，
所以只记录不擅改）：

1. `DSH_PERMISSION_MODE=danger-full-access` + token 只读绑定进容器
   → 容器内任意进程（含模型拉取的任意 npm 包）可读 token 并调用 `/sh`、`/fs`、`/services`；
2. `DEEPSEEK_API_KEY` 作为**命令行参数**传给 proot，会出现在 `/proc/<pid>/cmdline`；
3. `addJavascriptInterface` 的 `DshAndroid` 对同 WebView 的所有 frame 可见，
   而 iframe 导航不拦（`handleExternalNavigation` 里 `!isMainFrame` 直接放行）；
4. `/key`（全局按键）不做白名单校验。

### C. 发布流水线

新增 `.github/workflows/release.yml`：打 `v*` tag 即自动

1. 装 `platforms;android-36` + `build-tools;36.0.0`（刻意**不用** `android-actions/setup-android@v3`，
   它内部跑 `sdkmanager tools` 会必然失败）；
2. 从 secret 还原签名 keystore；
3. `assembleRelease`；
4. `apksigner verify --print-certs` + `aapt2 dump badging` 独立验签；
5. 产出 `Tdsh-<version>.apk` 与 `SHA256SUMS.txt` 一起发到 Release。

签名指纹（**认准这一个**，与上游不同）：

```
SHA-256: 48:FA:9A:DA:55:A9:9A:85:CD:8B:00:2A:F3:74:85:5F:C1:CA:6C:D2:0F:D2:45:04:20:4C:87:E5:09:CC:DF:54
```

---

## v0.2.7

（`versionCode 31 → 32`，同签名，可直接覆盖安装。）

### 「进不去就自动停用第三方插件」—— 现在真的自动了

**改之前（0.2.2 ~ 0.2.6）**：所谓"自动"只做了一半 ——

| 第几次失败 | 以前的行为 |
| --- | --- |
| 第 1 次 | 只弹一个自救面板，要用户**看懂并点**「停用并重启」 |
| 第 2 次 | 才自动进安全模式，但**仍然要用户点一下「重启」** |

而用户此刻面对的是一屏白：让他先读懂面板、再点按钮，本身就是负担。
更别说面板上还有三个按钮要选。

**改之后（0.2.7）**：**第一次上报就动手，不用点任何东西** ——

1. 上报文本里**点名了**某个插件（`xxx: pending (waiting for service: …)`）
   → 只停它，最精准；
2. **没点名**（比如"空白 25 秒"这种没有任何文字的上报）
   → 停掉**全部第三方插件**（等价于安全模式）；
3. 然后**自动重启** DSH —— 界面自己回来。

停用清单记在 App 的 prefs 里，包目录也真的挪到了 `.dsh-disabled/`，
所以「手机权限 → 插件安全模式」点一下就能恢复（见 0.2.3 的修复）。

**为什么必须有"最多自动动手 2 次"的上限**：如果界面起不来**根本不是插件的问题**
（容器坏了 / 网络断了 / 版本不匹配），那"停用插件 + 重启"永远不会成功 ——
没有上限就是**无限重启**，用户会看到界面一直闪、插件还一个个消失。
超过上限就停止自动动手，改成亮面板把决定权交回用户，
并提示「手机权限 → 复制运行日志」。

**顺带的加固**：`dsh-phone-files`（自带的手机文件插件）也加进了"受保护"名单 ——
它是 App 自带的、已知可用的，不该被自救停掉。

**怎么验证的**：往 profile 里塞一个**真正会卡住界面的第三方插件**来复现用户场景 ——
`node_modules/dsh-test-bad`（有 `package.json` / `cordis.patch.yml` / `lib/*.js`，
服务端能正常加载，**客户端 `inject = ["slots","settingsScope"]` 等一个 0.2 里
已经不存在的服务**），并把它登记进 `dsh.profile.bundles` 与 `dependencies`。
这就是用户截图里那个报错形态。然后**全程不做任何操作**，只看 App 自己干了什么。

真机结果（vivo V2408A / Android 16，App 报告文件原文）：

```
⚠️ 前端自检：插件可能把界面卡住了
Failed to load plugins
web boot: 1 entry did not activate
dsh-test-bad: pending (waiting for service: settingsScope)
  [自救·自动停用并重启] 停用 1 个插件；现在加载：@deepseek-ai/dsh-base、
      @deepseek-ai/dsh-web-app、dsh-phone、dsh-phone-files；待恢复：dsh-test-bad
     判定依据：上报里点名了 dsh-test-bad · 文本特征：插件相关
  · 容器已停止，正在自动重启（不用管它）
    dsh| dsh web: http://127.0.0.1:3080/?token=D2tfJEddU7…
  WebView 加载: http://127.0.0.1:3080/?token=D2tfJEddU7…
  ✅ 服务就绪（前台服务）
  ⏱ TIMING +29463ms  WebView 页面加载完成
  ✅ 界面正常，启动失败/自动自救计数已清零
```

| 观察点 | 结果 |
| --- | --- |
| 有没有自动动手 | ✓ 第 1 次上报就停用，**全程没有点过任何按钮** |
| 停得准不准 | ✓ 只停被点名的 `dsh-test-bad`；官方两个包 + 两个自带插件原样保留 |
| 停得彻不彻底 | ✓ 从 `bundles` 和 `dependencies` 都摘掉了，包目录也被挪到 `node_modules/.dsh-disabled/` |
| 能不能恢复 | ✓ App prefs 里记下了 `disabled_bundles=["dsh-test-bad"]` 和原依赖声明 `file:./dsh-test-bad-1.0.0.tgz` |
| 界面回没回来 | ✓ 自动重启后页面加载完成，会话内容正常显示 |
| 计数会不会卡住 | ✓ 恢复后 `boot_fail_count` 与 `auto_fix_count` 都被 `pageReady` 清零（`shared_prefs` 里实测为 0） |

> 顺带一个发现：**光"登记一个不存在的包名"是测不出来的** —— 现在的 DSH 遇到
> 无法解析的 bundle 只会打一行 `skipping profile bundle "…"` 然后照常启动，
> 界面根本不坏。必须造一个"能加载、但客户端等不到服务"的插件，
> 才会复现出用户那种白屏。这条记下来，免得下次又白测一轮。

---

## v0.2.6

（`versionCode 30 → 31`，同签名，可直接覆盖安装。）

### 平板：**会话列表现在默认可见**

**用户反馈**：平板上界面还是原生 DSH —— 找不到会话列表。
（设置入口那条在 0.2.4 已修，这一版修的是会话。）

**先把 DSH 在平板上的真实行为量清楚**（`wm size 1600x2560` + `density 320`，
逻辑宽 800dp，就是绝大多数平板竖屏那一档）：

| 逻辑宽度 | 侧边栏 | 会话行 |
| --- | --- | --- |
| 360dp（手机） | 抽屉，点左上角鲸鱼唤出 | 抽屉打开后有 |
| **800dp（平板竖屏）** | **56px 的图标轨道** | **0 条 —— 根本没进 DOM** |
| 1707dp（平板横屏 / 大屏） | 280px 的完整侧边栏 | 5 条都在 |

三个关键结论：

1. 中间那一档 DSH 只给一排图标（新建会话 / 插件 / 添加工作区 / 搜索会话 / 设置），
   **没有任何会话列表** —— 用户连"怎么换会话"都找不到；
2. `localStorage` 里**没有**任何"侧边栏展开/收起"的开关 ——
   这是 DSH **按宽度**做的响应式行为，不是"状态被收起了"；
3. 因为会话行**压根没渲染**，纯 CSS 救不回来（隐藏和没渲染是两回事）。

**怎么解决的**：侧边栏里有一个 `aria-label="打开侧边栏"` 的按钮，
大小是 **0×0（完全看不见）**，但**点它真的有效** ——
实测点一下侧边栏立刻 `56 → 280px`、会话行 `0 → 5`。
所以补丁现在会在**宽屏（≥700px）**下、页面加载后点它一次，把完整会话列表带出来。

**有意只点一次（最多 3 次兜底）**：用户手动收起侧边栏是**有意的**，
不能每次 DOM 变动都抢回来 —— 那会变成"我一收它就自己弹回来"。
手机上这个函数直接退出：窄屏抽屉本来就该是收起的（那是 `patchSidebar` 的活）。

**真机实测**：

| 场景 | 结果 |
| --- | --- |
| 平板 800dp（`wm size 1600x2560` + `density 320`） | ✓ **加载即展开**：左侧 新会话 / 插件 / 工作区 `root` + 4 个会话 + 设置；右侧对话区仍然舒适 |
| 手机 360dp | ✓ 抽屉仍是收起的、鲸鱼按钮还在（`data-dsh-rail-hidden=1`、`sessionRows=0`）—— **无回归** |

> 顺带说明：这一版**没有**改「正文列限宽」和「把宽度无关的修复放给平板」——
> 那两项用户这次没选，先不动。

---

## v0.2.5

（`versionCode 28 → 29`，同签名，可直接覆盖安装。）

### 「选完文件，什么都没加上」—— 0.2.4 只修了一半

**实地证据**（用户发来的两段录屏）：点 `+ → 文件`，打开的是
**vivo 的「安全访问」选择器**（不是标准 DocumentsUI），在里面选中一张 JPEG，
点**「确定」**，回到界面 —— **输入框空的、没有任何报错**。
另一段录屏里用户还在分类里翻找（图片分类是空的），最后也没能加上。

**0.2.4 的缺口**：那一版是"先探测这个 URI 读不读得到，读得到就直通"。
可是 —— **探测跑在应用进程里，真正去读它的是 WebView 的渲染进程**。
云盘 / 相册 / 厂商安全选择器给出的 `content://` 很多是"只有收到选择结果的
那个进程能读"：应用进程探测通过，渲染进程照样打不开；
而 **WebView 读不到内容时不会报错，它只是当作用户什么都没选**。
于是现象就和"点了没反应"一模一样。

> 这个坑不是我们独有的：公开的 WebView 封装库里也有同一个修复
> ——"把选中文件的 content URI 复制到 app 私有缓存后再传给 WebView，
> 解决云盘、系统相册、媒体库等 URI 渲染进程无法读取导致上传内容为空的问题"。

**修法**：不再探测，**一律拷贝**。

1. 内容先落到 `cache/attach/<毫秒>/<原文件名>`；
2. 交给 WebView 的是**由本 App 自己的 FileProvider** 提供的 `content://`
   —— 读它走的是我们自己的进程，跨进程授权问题从根上消失；
3. 拷贝放**后台线程**（几十 MB 的文件在主线程上拷会把界面卡住甚至 ANR）；
4. 超过 **100MB** 不拷贝、直接直通（不给一个大视频白等好几秒）；
5. 副本**每天清一次**（否则会悄悄吃掉几百 MB，而 cache 用户既看不见也清不掉）；
6. 文件名**保持原样**。之前叫"时间戳_原名"，而那串时间戳会显示在附件卡片上
   （界面取 URI 最后一段），看着就像出了 bug。

**真机实测**（vivo V2408A / Android 16）：

| 场景 | 结果 |
| --- | --- |
| 图片（104KB jpg） | ✓ 输入框出现缩略图 · `cache/attach/1790818656547/DSH-arrow-4x3.jpg` |
| 视频（**32MB** mp4） | ✓ 卡片显示 `Lv_0_20261001025450.mp4 / MP4 31MB`（名字干净） |
| 报告文件 | ✓ `[附件] 已拷贝进 cache 再交给界面：content://com.android.providers.media.documents/document/…` |

**必须说清楚的一点**：用户那台机器上的 vivo「安全访问」选择器，我这边**复现不出来**
（本机即使撤销存储权限，出来的仍是标准 DocumentsUI）—— 那是 ROM 版本差异。
所以 0.2.5 是**按机制修的 + 针对性兜底**，不是"在出故障的那台机器上验证过"。
为此专门加了 `[附件]` 诊断行（写进报告文件，「复制日志」一次带走）：
万一 0.2.5 之后还有人报加不上，日志能直接看出卡在哪一层、选择器返回了什么。

---

## v0.2.4

（`versionCode 27 → 28`，同签名，可直接覆盖安装。）

### 一、「用久了白屏、而且进不去」

**用户反馈**：用久了界面白屏，重开 App 也进不去。

拆开来是**三种成因**，共同点是"没人管就永远是白屏"：

| 成因 | 为什么以前好不了 | 现在的处理 |
| --- | --- | --- |
| ① WebView 的**渲染进程被系统回收** | 用久了必然发生（整机内存紧张时系统优先杀它）。默认处理是**把整个 App 杀掉**；就算没杀，这个 WebView 实例也已经废了，而重开 App 走的是 `onResume`（Activity 没重建、WebView 没换）→ 白屏进不去 | `onRenderProcessGone` 里换一个全新的 WebView（`recreate`）；5 分钟内反复被回收 3 次以上就退回日志界面给「重试」，不无限打转 |
| ② **容器里的 dsh 进程掉了** | 前台服务会把它拉回来，但**新地址（token 变了）只写进了 `DshService`**，页面还指着旧地址。以前只有 `onResume` 会比对地址 —— 用户一直停在 App 里，就永远等不到那一刻 | 前台**心跳**：每 5 秒比对一次容器地址，变了立刻重载；容器不在时明确提示"正在自动重启" |
| ③ **页面自己白屏**（前端卡死 / 断网后没恢复） | 启动时的看门狗只管"第一次进不去"，进去之后就不管了 | 心跳里用 JS 量正文长度，连续 4 次（约 20 秒）为空就主动重载一次（30 秒节流，避免闪烁） |

**真机实测**（vivo V2408A / Android 16）：**App 全程停在前台**，从外部直接杀掉容器进程
（`proot` + `node dsh` 一起 kill），然后什么都不做 —— App 的报告文件里留下：

```
  · 容器已停止，正在自动重启（不用管它）
    dsh| dsh web: http://127.0.0.1:3080/?token=kPjDZC91…
  dsh 就绪: http://127.0.0.1:3080/?token=kPjDZC91…
  · 心跳发现容器地址变化，自动重连
  WebView 加载: http://127.0.0.1:3080/?token=kPjDZC91…
```

页面自己回来了，**不需要切后台、不需要重开 App**。修之前这种情况只会一直白着，
用户唯一的出路是"杀 App / 卸载重装"。

**①（渲染进程被回收）也做了真机验证**：用 CDP 的 `Page.crash` 精确打崩 WebView 的
渲染进程（它是独立的 `sandboxed_process`，这条路真实适用），结果是：

| 观察点 | 结果 |
| --- | --- |
| App 进程 | **`pid` 没变（存活）** —— 没有这个处理时，安卓的默认动作是把整个 App 杀掉 |
| App 报告文件 | `· 界面渲染进程被系统回收（崩溃），正在重建界面…` |
| CDP target | 出现**新旧两个 page target**（旧的那个已死），即确实换了一个新 WebView |
| 界面 | 会话内容原样回来，输入框可用 |

> 取证说明：这台 ROM 会把第三方应用自己的 `Log.i` 全部丢掉（logcat 里一条都没有，
> 只有内核 audit 行）。所以上面的证据取自 App 自己的报告文件
> （`files/probe/report.txt`，和「复制日志」按钮读的是同一个文件）；
> 渲染进程那条另外要靠 `adb shell ps` 看进程存活、以及 CDP 的 target 列表。

### 二、「无法添加图片」

**现象**：从文件管理器的「最近」选文件是好的；**从「相册」选的图片，点完"完成"回到界面什么都不发生**。

**根因**：文件选择回调里我们只做了一件事 —— 调一次
`FileChooserParams.parseResult()`。而各家相册/云盘返回的 `content://` 形态并不统一
（URI 可能在 `getData()`、可能在 `ClipData`、有的非标准地塞在 extra 里），
更要命的是 **WebView 读不到内容时不会报错，它只是当作用户什么都没选** ——
于是用户看到的就是"点了没反应"。

**修法**（新增 `Attach.java`，三层兜底）：

1. **自己拼 Intent**：把 MIME 类型、是否多选、以及 **读权限 flag** 都明确写出来，
   不再依赖各家实现对 `createIntent()` 默认值的理解；
2. **结果解析兜底**：`parseResult` 拿不到就自己从 `data` → `ClipData` → `extras` 里挖；
3. **逐个 URI 真的读一个字节**：读不到就拷进自己的 cache，改用**我们自己的
   FileProvider** 授权给 WebView —— 对方 provider 再古怪也影响不到后面。

**真机实测**（同一条 vivo 相册路径）：

| | 结果 |
| --- | --- |
| 修前（0.2.3） | 2 次尝试，2 次都**没有**加进去 |
| 修后（0.2.4） | 同样路径 2 次尝试，2 次都**正常加进去**（输入框出现缩略图） |

> **诚实说明**：实测中第 3 层（拷贝）**没有触发** —— 缓存目录 `cache/attach/` 根本没生成，
> 说明问题出在更上游的"拿到可解析的结果"这一步，起作用的是前两层。
> 另外加了 `[附件]` 诊断行写进报告文件（原因同上：这 ROM 丢日志），
> 万一以后还有人报"加不上"，报告里会直接写明是哪一层、以及选择器返回了什么。

### 三、平板用户看不到「手机权限 / 白名单」等本机设置

**根因**：`tools/patch.js` 的 `apply()` 里有一句 `if (!narrow) return;`
（`narrow` = 宽度 < 700px），而**注入本机设置入口的那一步在它后面**。
于是 ≥700px 的设备（平板）整个补丁在这里就返回了 —— 设置里根本没有
「API Key」「手机权限」两项，而 DSH 原生界面又没有别的入口能进本 App 的设置。
结果就是：**平板用户进不去白名单、插件市场、安全模式这些页面**。

**修法**：把这两项的注入移到窄屏判断**之前**。它们注入的是"点了打开安卓原生界面"
的按钮，跟窄屏布局毫无关系（注入本身是幂等的）。

**真机实测**：用 `wm size 1600x2560` + `wm density 320`（逻辑宽度 800dp，落在平板区间）：

| 步骤 | 结果 |
| --- | --- |
| 打开 DSH 设置 | ✓ 分类列表底部出现注入的 **API Key** 与 **手机权限** |
| 点「手机权限」 | ✓ 正常打开原生页面（手机控制 · 白名单已选 154 个 / 插件市场 / 常驻服务 / 内核升级 / 桌面图标 / 环境安装源 / 插件安全模式） |

### 四、其它

- 0.2.3 里为验证安全模式塞的一次性临时代码已清理（假插件登记、`depsPut` / `assetExists`、
  调试入口、临时放开的 `exported`）。
- 附件的诊断行会写进报告文件；用户点「复制日志」一次就能带走。

---

## v0.2.3

（`versionCode 26 → 27`，同签名，可直接覆盖安装。）

### 一、「停用插件」之前**根本没有停用** —— 这次是真停了

**用户原话**：安全模式的停用功能并不存在，不能真的停用。

**现象**：在「插件安全模式」里点了停用，插件照旧被加载，界面照旧卡在白屏。

**根因**：0.2.2 只做了一件事 —— 把包名从 profile 的 `dsh.profile.bundles` 里删掉。
但 `bundles` 只是"加载清单"，DSH 还会按 `dependencies` 和自己的库存把包找回来。
**配置里少一行 ≠ 它不被加载。**

**修法**：停用一个插件，现在同时做三件事：

1. 从 `dsh.profile.bundles` 摘掉（决定加载谁）；
2. 从 `dependencies` 摘掉 —— 原来的声明记在 App 的 prefs 里，恢复时**照原样写回**；
3. 把 `node_modules/<包名>` **整个目录挪到** `node_modules/.dsh-disabled/` ——
   包目录都不在了，它没有任何可能被加载。

「恢复全部」做的是逆操作：目录挪回原位 + 依赖声明写回。
**挪走而不是删除**，所以"回退到装插件之前"是真的能回去的。

**真机实测**（vivo V2408A / Android 16）。为了测到这条路径，往 profile 里登记了一个
**真实存在目录、但内容为空**的假插件 `dsh-debug-hang`（复现"第三方坏插件"），
然后**走界面点**，看 logcat（tag `DSH_SAFEMODE`）：

| 操作 | logcat 实证 |
| --- | --- |
| 界面点「插件安全模式 → 进入安全模式」 | `判定要停=[dsh-debug-hang]` → **`挪走包目录 dsh-debug-hang → true [源还在=false 目标目录在=true]`** |
| 界面点「插件安全模式 → 恢复全部」 | **`挪回包目录 dsh-debug-hang → true [坟场里还有=false 原位目录在=true]`** |
| 清理测试插件后重启 | `现 bundles=[dsh-base, dsh-web-app, dsh-phone, dsh-phone-files] · 待恢复=[]` → `就绪: http://127.0.0.1:3080/` |

`源还在=false` / `原位目录在=true` 这两项是关键：它们说明**目录真的被移走了、又真的被移回来了**，
而不只是配置里改了一行。

> **测试方法上的一个坑（记下来免得再踩）**：上一轮之所以"测了但没测到"，
> 是因为假插件只写了配置、没建目录，于是走的永远是
> `包目录不存在（只改配置）` 这条分支；第二次补上了"建目录"，
> 却又被"同名 tgz 已登记 → 跳过"的判重逻辑挡在了前面，目录还是没建成。
> 两次都"跑了测试、没跑到要测的那行代码"。这次的假插件直接建空目录，
> 并且**不在测试里依赖判重逻辑**，才真正覆盖到 `renameTo`。

### 二、新增自带插件：手机文件（`dsh-phone-files`）

DSH 的**右侧栏**新增一个「**手机文件**」标签页，用来把手机里的文件喂给会话：

- **只读浏览**：↑ 上一级 / 根目录 / 刷新；
- **多选**：逐个点文件名选中；
- **加入会话**：把选中文件的**路径**写进输入框（React 受控编辑器，用
  `execCommand('insertText')` 写，不能直接改 `textContent`，否则 React 不认）。

有意**不做**删除/移动/重命名：v1 只解决"把文件给 DSH 看"这一件事，
文件操作的风险不值得在这个版本引入。写入的是**路径**而非文件本体 ——
共享存储本来就挂进了容器，agent 自己读得到。

真机实测：标签页注册 ✓、目录列表 ✓、多选 ✓、加入会话后输入框里出现
`/storage/emulated/0/Alarms/system_ftnn_gbid.mp3` ✓。

### 三、其它

- 清理了 0.2.2 遗留的临时代码（`installPhonePlugin` 里为验证塞的假插件分支、
  `assetExists` / `depsPut` 两个临时辅助方法、`PhonePermActivity` 里的调试入口、
  `AndroidManifest` 里临时放开的 `exported`）。
- `Env.debugAddFakeBundle` / `debugRemoveFakeBundle` 仍然保留（文档注明"仅调试"），
  下次要复现同类问题可以直接调用。

---

## v0.2.2

### 装了第三方插件之后**界面再也进不去** —— 现在 App 会自救

**现象**（用户反馈 + 截图）：装了两个插件（`dsh-speech`、`dsh-mobile-gateway`）之后，
DSH 只显示一屏

```
Failed to load plugins
web boot: 2 entries did not activate
dsh-speech: pending (waiting for service: settingsScope)
dsh-mobile-gateway: pending (waiting for service: settingsScope)
```

或者干脆白屏。**而 App 在"服务就绪"之后已经把状态栏收起来了** ——
用户连「重试」都点不到，唯一的出路是卸载重装（等于把 150MB 容器再下一遍）。

**根因**：DSH 0.2 改过一批内部服务名（`settingsScope` → `settings` / `settingsSchema`）。
为 0.1.x 写的插件在客户端声明 `inject = ["slots", "settingsScope"]`，
永远等不到那个服务 → 前端一直 pending → 整个 GUI 起不来。
**这不是本 App 的问题，但必须由 App 兜住** —— 用户此刻是最无助的状态。

**做了四件事**：

- **前端自检**（`tools/patch.js` 的 `bootWatchdog`）：页面出现
  `Failed to load plugins` / `did not activate` / `waiting for service` 立刻上报；
  25 秒后主界面仍空白也上报（兜住"没有任何文案的白屏"）；正常启动则静默清零计数。
- **自救面板**：一旦触发，**状态栏自动亮回来**（关键：让用户重新有可点的入口），
  弹窗说清原因、列出从报错里抠出的可疑插件名，给三个出口：
  **停用并重启** / **安全模式** / 复制日志。
- **安全模式**：直接改 profile 的 `bundles`（真正决定"加载谁"的地方），
  只留 `dsh-base` + `dsh-web-app` + 自带的 `dsh-phone`；被摘掉的记在 App 自己的
  prefs 里，**可一键恢复**。恢复入口：「DSH 设置 → 手机权限 → 插件安全模式」。
- **连续两次失败自动进安全模式**：坏插件不会自己好，不该让用户在同一个坑里反复点重试。

**真机实测**（vivo V2408A / Android 16）。为了测出真实行为，往 profile 里塞了一个
**不存在的 bundle**（复现"插件加载失败"），再走完整链路：

| 步骤 | 结果 |
| --- | --- |
| 注入假插件并重启 DSH | ✓ 自救面板自动弹出，并列出 profile 里登记的 4 个插件（含那个假的） |
| 点「安全模式并重启」 | ✓ logcat 实证：`判定要停=[dsh-boot-hang-test]` → `停用成功 剩余=[dsh-base, dsh-web-app, dsh-phone]` |
| 「手机权限 → 插件安全模式」 | ✓ 显示"已停用 1 个插件 · 点这里恢复" |
| 点「恢复全部」 | ✓ 回到"正常（所有插件都会加载）"，插件重新登记 |
| 移除测试 bundle 后 | ✓ 完全干净，无残留 |

> 说明：前端自检的两条判据（`Failed to load plugins|did not activate|waiting for service`
> 与"25 秒白屏"）另外用**用户截图里的原始报错文本**做了正则验证，能命中并抠出
> `dsh-speech` / `dsh-mobile-gateway` 两个包名。
>
> 调试用的 `Env.debugAddFakeBundle` / `debugRemoveFakeBundle` 保留在代码里
> （文档注明"仅调试"），下次要复现同类问题可以直接调用；界面上那三行调试入口已删掉。

---

## v0.2.1

三个**来自用户反馈**的问题：环境装不上、白名单里的条目看不见/取消不掉、非大陆地区装不上环境。

### ① "新版本环境装不上" —— 下载不校验 + 坏包被反复使用

**现象**（用户截图）：初始化跑到 4 分 20 秒，满屏 `proot error: '/usr/bin/env' not found`，
npm 连试两个源都退出码 1，最后"Node 无法运行"。用户点「重试」也没用。

**根因**（两条，都会导致同一个死循环）：

1. **下载从不校验字节数**。`download()` 拿到了 `Content-Length` 却**从不比对** ——
   服务器/代理中途断开时，截断的归档会被当成"下载成功"重命名保留，
   而"归档是否可用"的检查只有 `> 20MB`（真实包 29.9MB），半截包轻松过关。
2. **只看 `/usr/bin/bash` 就判定"装好了"**。归档按**字母序**解压，
   `usr/bin/bash` 排在 `usr/bin/env` **前面** —— 解压中断（截断包、或存储空间不足）
   恰好停在这一段时，bash 在、env 不在，于是每次重试都"跳过下载解压"，
   然后在 proot 里报 `'/usr/bin/env' not found`，Node/npm 必然全崩。

**这就是"装不上、点重试也没用"的完整链条**，而且那屏日志（npm 失败、node 自检失败）
指向的方向完全是错的，白等好几分钟。

**改了四处**：

- 下载**必须字节数一致**（服务器给了 `Content-Length` 就一个字节不能差；
  没给就不得小于已知体积），任何中途失败都删掉 `.part`，绝不留半截文件；
- rootfs 解压后**核对 6 个关键文件**（`env`/`bash`/`bin/sh`/`os-release`/libc/apt），
  不通过就**丢掉重下**，并逐个源重试 —— 死循环从这里被打破；
- **空间预检**：装之前先看可用空间，不够就直说"可用 X MB，至少需要 Y MB"，
  不再把"没空间"伪装成"下载失败"；
- 容器没装好就**到此为止**：不再往下跑 TEST 8~11 和 Phase 2，日志直接指向真正的原因。

顺带修掉一个**已经 404 的备用源**（清华 `nodejs-release`，2026-09 复测），
换成了阿里云 + 中科大。`Env.isInstalled()` 也补上了 `/usr/bin/env` ——
否则"快速启动"这条捷径会跳过自检，直接带着坏容器进 proot。

### ② 白名单：计数与实际不符、有的条目取消不掉

**现象**（用户反馈）：标题写着"已选 21"，列表里只有 20 行；多出来的是
`com.hihonor.android.launcher`（荣耀桌面）—— **看不到，所以也没法取消**。

**根因**：白名单页只从"桌面应用查询"（`ACTION_MAIN + CATEGORY_LAUNCHER`）建列表，
而**桌面类应用不响应这个查询**。它确实在白名单里（计数里有它），却没有对应那一行。

**改了**：

- 白名单里的**每一项都保证出现在列表里**：查不到的补一行，标注「（不在桌面列表）」，
  照样能勾选/取消；计数与行数永远一致；
- 新增 **「取消全选」**（先确认，且**只改内存不落盘**，必须点「保存白名单」才生效）；
- 顺手统一了「一键添加所有应用」的语义：它以前**立刻落盘**，提示却说"记得点保存"，
  两者说的不是一件事，现在两个批量按钮行为一致；
- 从源头堵住来源：**桌面 / 系统界面 / 输入法 / 我们自己**不再收到
  "要不要加入白名单"的一键放行通知 —— 放行它们没有意义，
  而一旦放行还可能显示不出来（这正是上面那个坑）。

### ③ 非大陆地区难装环境 → 首次启动选地区

**根因**：镜像的快慢是有地区性的，而原来把**国内源优先写死在代码里**。
海外用户走阿里云/中科大会慢到触发下载停滞判定，最后装不上。

**新增**：首次启动问一次「中国大陆 / 非中国大陆」，之后可在
「手机权限 → **环境安装源**」里改。按地区自动切换：

| 用在哪 | 中国大陆 | 非中国大陆 |
| --- | --- | --- |
| rootfs（Ubuntu base） | 阿里云 → 中科大 → 南大 → 官方 | 官方 → 阿里云 → 中科大 → 南大 |
| Node.js 二进制 | npmmirror → 阿里云 → 中科大 → 官方 | 官方 → npmmirror → 阿里云 → 中科大 |
| 容器内 npm 源 | npmmirror | registry.npmjs.org |
| 容器内 DNS | 223.5.5.5 优先 | 8.8.8.8 / 1.1.1.1 优先 |
| 容器内 apt 源 | 阿里云 | archive.ubuntu.com |

改地区会**立刻写进已经装好的容器**（apt 源 + `/root/.npmrc`），
所以之后装插件、升级内核也跟着换源，不需要重装环境。
内核升级的版本检测、插件市场的搜索也都按地区取源了
（搜索仍以官方源为主：实测 npmmirror 的 `/-/v1/search` **不认 `keywords:` 限定**，
同一个查询官方返回 6395 条、它返回 0 条，用它当主源等于把插件市场弄坏）。

### ④ 顺手修的小东西

- 「让 DSH 打开某个应用」不再**模糊匹配出别的应用**：带点的串（包名）必须完全一致，
  应用名只在唯一命中时才认，命中多个会把候选列出来让用户说清楚 ——
  起因是用户传了一个**不存在的包名** `com.hihonor.inputmethod`，
  模糊匹配命中了荣耀桌面，看起来像"莫名跳回桌面"。
- 用户可见的文案里残留的字面量 `**`（安卓文本框不认 Markdown，会原样显示）清掉了。
- 文档里那条"会话条目要点两次"的说明**已经过时**（0.1.21 就改回单击了），一并订正。

**真机实测**（vivo V2408A / Android 16）：

| 项 | 结果 |
| --- | --- |
| 首次启动弹出地区选择 | ✓ 选完立刻按地区初始化 |
| 完整自检（rootfs 校验/空间/apt 源/npm 源） | ✓ 一次通过，正常进 DSH |
| 白名单页计数与行数 | ✓ 已选 154 / 共 154 |
| 把某个已勾选应用**临时从桌面列表禁用**后 | ✓ 仍显示「（不在桌面列表）」那一行且可勾选（旧版这里就是"看不到、取消不掉"） |
| 「取消全选」→ 确认 → 不保存退出 | ✓ 勾选全清、计数归 0；重进白名单仍是 154/154（证明没悄悄落盘） |
| 环境安装源来回切换 | ✓ 每次都提示"容器里的 apt 源与 npm 源已同步更新" |

---

## v0.2.0

按用户要求"全部优化完毕后把版本更新到 0.2"—— 这一版是**收口版**：
把上一版返回键留下的那个问题真正修掉，版本号正式提到 `0.2.0`（`versionCode 23`）。

### ① 返回键：在插件页按返回，**插件页现在真的退得掉**

**问题**（用户反馈 + 截图）：在插件页按返回，抽屉是拉开了，**但背景还是插件页**。

**根因**（真机实测，不是猜的）：插件页占的是**中间栏**，而 DSH 在插件页打开时
**不给任何会话行打 `aria-selected`** —— 进插件页后抽屉里那几行**全都不高亮**。
于是返回键处理里再问"当前会话是谁"已经问不出来，只能走进"把抽屉拉开、让用户自己点"
的安全退化。**这就是"按返回了背景还是插件页"的直接原因。**

> 更早那版"自动切走再切回"失败是另一个原因：回切时拿 `innerText` 前 24 个字去比，
> 而**相对时间会变**（"刚刚" → "1天"），一比就比不中，插件页顶不掉。

**修法**：趁**还能看到高亮**的时候（每次界面刷新都会跑 `apply()`）把当前会话记下来 ——
`rememberCurrentSession()` 存三样，按可靠性依次用：

1. **DOM 节点本身** —— React 按 key 复用元素，切走再回来还是同一个；
2. `data-row-key`（形如 `session:<uuid>`）；
3. **标题前 8 个字** —— 只取标题、**不碰相对时间**（时间会变，标题不会）。

插件页按返回就依次做三件事：**切到另一条会话把插件页顶掉 → 切回记下的那条 → 收起抽屉**。
全程用 `__dshHoldDrawer` 压住"点会话就收抽屉"，只在最后收一次，不会出现
"抽屉先回去、又弹回来、再跟对话一起收"。没有别的会话可中转、或会话行还没渲染出来时，
**安全退化**成原来的"只拉开抽屉"，绝不把返回键弄坏。

**真机实测**（vivo V2408A / Android 16，release 包，跑了两轮）：

| 场景 | 结果 |
| --- | --- |
| 在「用心理学传播学帮想回复」里进插件页 → 按返回 | 插件页消失，回到**同一个**会话 ✓ |
| 先切到「Termux 运行环境确认」再进插件页 → 按返回 | 回到 **Termux**（记住的是最后一次选中的会话）✓ |
| 进插件页时 | 抽屉自动收起、「添加插件」完整可见、鲸鱼隐藏 ✓ |
| 返回全程 | 抽屉只在最后收一次，没有来回弹 ✓ |

> 顺带说明：切换会话后 DSH 自己会聚焦输入框、键盘弹出 —— 真人点会话切换也一样，
> 不是这次改动引入的。

### ② 文档版本号跟进

`安装与使用说明.md` 里的文件名与末尾版本标注从 `0.1.21` 更新为 `0.2.0`。

### ③ 顺手补的两个工具

- `tools/make-share-package.ps1`：分享包以前是临时敲命令拼的，容易漏文件
  （`shizuku\` 里的 APK、或者把签名密钥顺手打进去）。现在固化成脚本，带敏感文件断言。
- `tools/shot.ps1`：真机截图。**别再用 `adb exec-out screencap -p > x.png`** ——
  Windows PowerShell 5.1 的重定向是文本模式，会把 PNG 的 `0x0A` 换成 `0x0D 0x0A`，
  拉回来的图直接损坏；走 `/sdcard` 中转 + `adb pull` 才是二进制安全的。

---

## v0.1.21

按用户截图逐条修的一轮：**会话点击冲突、鲸鱼挡视线、插件页出不来、图标不统一**。

### ① 会话条目：单击切换 + 「…」常显（去掉"两次点击"）

**问题**（用户截图一）：连点两下历史会话会弹出**重命名** —— 那是上一版"两次点击"
方案和"切换会话"打架了。

**过程**：按用户要求改成"长按出菜单"，写了**两版**（`touchstart`+定时器、
`pointerdown/up` 计时），实测**都不行**，而且根因不在我们这边：

> **DSH 的 Menu 组件带 `closeOnPointerLeave: true`** —— 手机上一抬手就会派发
> `pointerleave`，菜单刚点开就立刻被关掉（打了计数器确认：按下计数 2、
> 到点计数 undefined）。长按这条路在触屏上立不住。

**最终方案**：**「…」常显**（CSS 让会话行右侧的「…」一直可见、可点）：

- 单击会话行 → 立刻切换会话（跟桌面端一致，不再有"必须先切走一次"）；
- 点「…」→ 弹菜单（置顶 / 重命名 / 分叉 / 归档）。
- 顺带**藏掉 0.2.0 新加的两个内联按钮**（归档会话 / 置顶会话）——
  用户明确说"三个点右边就是归档，很容易误触"，而这两项在「…」菜单里本来就有。

实测：单击行切换 ✓；点「…」弹出 `置顶会话/重命名/分叉会话/归档会话` ✓。

### ② 鲸鱼挡视线 → 右侧栏 / 插件页打开时隐藏

**问题**（截图二/三/五）：浮动鲸鱼固定在左上角 (12,12) 34×34，
实测正好压住右侧栏的「关闭」和插件页的标题。

用户说了"宁可隐藏也不要拖动" → 两个界面打开时直接 `display:none`：

```css
body:has([data-sidebar-right-panel][data-sidebar-right-open]) #dsh-rail-btn,
body:has([data-plugin-panel]) #dsh-rail-btn { display:none!important; }
```

### ③ 返回键分层：右侧栏先关标签页，再收面板

**问题**（截图三）：在终端/文件标签页里按返回，会**直接回到对话界面**，跳了一层。

现在：面板里开着标签页 → 返回先**关掉那个标签**（回到面板首页）；
再按一次才收起整个面板。

### ④ 插件页：抽屉自动收起 + 有路可退

**问题**（截图四/五）：点「插件」进入插件页后，**抽屉不收**（正好盖住插件页右上角的
「添加插件」按钮，实测那个按钮在 x=236..331，压在 280px 宽的抽屉底下），
而且该页**没有任何返回入口**（没按钮、返回键也没用），进去就出不来。

- 抽屉：把「插件」入口加进"选完就收"的名单 ✓
- 返回：试过"自动切走再切回来"把插件页顶掉，但**抽屉会来回弹、还切到了空白会话**
  （用户反馈"先回去、又弹回来、再跟对话一起收"）。
  用户给了两个选择，选了后者：**返回 = 拉开抽屉**，谁点哪个会话就进哪个 ——
  一次动作，不再来回弹。

### ⑤ 图标：统一到 16×16 网格，API Key 改成竖着的钥匙

**问题**（截图六）：API Key / 手机权限的图标**大小和线条粗细跟别的不一致**。

**根因**：原生图标画在 **16×16 网格、描边 1.3**；我最初按 24×24 画的，
塞进 16px 的 svg 里描边被缩成 ~1.07px、图形也偏小。

**改法**：把路径重画到 16×16 上，并且**不再覆盖原生 svg 的 viewBox**。
另外发现原生的路径是**填充型**的（computed `stroke` 是 none），
所以我们的线条必须包一层 `<g fill="none" stroke="currentColor" stroke-width="1.3">`
—— 否则图标会整个消失（实测踩到过）。

API Key 按用户要求改成**竖着的钥匙**，钥匙柄是**空心的圆环**。

实测：7 个图标全部 `viewBox 0 0 16 16 / stroke-width 1.3px / 16×16` 完全一致。

## v0.1.20

**设置界面重做**：向原生设置和插件页看齐，去掉所有「（本机）」和那一堆解释性小字。

### 用户的原话

> 现在的设置界面过于杂乱了……过多杂乱的解释，这些完全可以舍弃，做的简约大气一些，
> 学习图1图2的风格，并且把（本机）的除了 api 以外设置类型都归到一个大类里面，
> 命名为"手机权限"，把"（本机）"都删除掉，学习插件以及原生的设置分类前用简易的
> 白色线条搭配文字。api 可以画一个简约的钥匙，手机权限可以画成一个简约线条构成的手机。

### 做了什么

**1. 设置列表收成两项，且带线条图标**

原来塞了 7 个「（本机）」入口，和原生分类混在一起一眼就能看出不是原生的。
现在只剩：

| 入口 | 图标 |
|---|---|
| **API Key** | 简约**钥匙**（线条） |
| **手机权限** | 简约**手机**（线条） |

其余全部（手机控制 / 白名单 / 插件市场 / 常驻服务 / 内核升级 / 桌面图标）
收进「手机权限」这个大类里。

图标怎么对齐原生的：**克隆一个原生分类按钮**（连它那个 svg 小图标一起），
再把 svg 里的路径换成我们的，于是尺寸、描边、颜色、hover 全都自动一致 ——
不用去猜 CSS Module 的哈希类名。`stroke="currentColor"` 保证它跟着主题色走。

**2. 新增「手机权限」大类页**

照着 DSH 插件页（DSH-IM / Agent 预设）的样子做：深色底 + 圆角卡片 + 一行标题 +
一行说明 + 右侧箭头。每项一行字，不再放解释：

```
手机控制    允许 DSH 操作哪些应用 · 白名单已选 4 个
插件市场    从 npm 搜索并安装 DSH 插件
常驻服务    让本地代理常驻自启 · CPA（CLIProxyAPI）就配在这里
内核升级    当前 0.2.0-rc.2 · 检测到新版本可一键升级
桌面图标    换桌面快捷方式配色 · 通知栏图标跟着一起换
```

**3. 手机控制页彻底去杂**

原来是十几个按钮叠加上五六段说明小字（"· 无障碍：快，但可能被系统/厂商关掉…"）。
现在按功能分成六张卡片，**长解释全删**，需要交代的压成标题下那一行小字：

```
无障碍服务 → DSH 靠它读界面、点控件
一次性授权 → 拿到它，无障碍被系统关掉才能自动补回来
截图       → 微信 / QQ 屏蔽控件树，只能靠截图看
操作方式   → 无障碍快；直接命令不依赖它，但读界面慢
应用白名单 → 只允许 DSH 操作这里勾选的应用
麦克风     → 只给容器里的 DSH 网页用，不给外部网站
```

白名单按用户要求**并进手机控制**（不再单独占一个入口），卡里有三个按钮：
「管理白名单」「一键添加所有应用」「把刚才那个应用加入白名单」。

**4. 白名单：一键添加所有应用**

用户特别强调的功能（原话带三个感叹号）。放在「手机控制」的白名单卡里，
也放在白名单页顶部。

> ⚠️ 这会**取消安全边界** —— 白名单是"只允许 DSH 操作这些应用"的唯一约束，
> 全加进去等于没有约束。所以点了之后先弹窗把后果讲清楚（明确写出
> "可以读取和操作任何一个应用"），确认了才执行。

**5. 其余页面统一底色**

插件市场 / 常驻服务 / 内核升级 / 桌面图标 / 白名单都换成同一套深色底，
按钮文案也一并缩短（例如"再加一道保险：开启录屏截屏（无障碍被关时用）"→"开启录屏截屏（兜底）"）。

### 踩到的坑

`Ui.row()` 一开始忘了设 `MATCH_PARENT`，于是卡片里可点的只有"标题+箭头"那么宽，
**点卡片空白处没反应** —— 看起来就像"点了没用"。已修（`Ui.java` 里留了注释）。

## v0.1.19

**桌面图标 + 通知图标**：8 套配色可选，通知栏跟着一起换。

### 先说硬限制（不是偷懒）

**Android 不允许第三方 App 用任意图片当桌面图标** —— manifest 里的
`android:icon` 必须是**编译进 APK 的资源**，运行时改不了
（能换图标的只有系统/桌面自己）。

官方留的唯一口子是 **`activity-alias`**：预先声明若干个桌面入口、每个带不同图标，
运行时用 `PackageManager.setComponentEnabledSetting` 只启用其中一个。
所以这里做的是"**预置 8 套配色，用户选一套**"——同一只鲸鱼，只换背景色。
好处是零新增图片资源（前景图本来就是透明的，直接复用）。

| id | 配色 | 背景 | 通知强调色 |
|---|---|---|---|
| white | 经典白（默认） | `#FFFFFF` | `#2F6BFF` |
| sky | 天空蓝 | `#DCE9FF` | `#2F6BFF` |
| mint | 薄荷绿 | `#D8F3F0` | `#0E8C7F` |
| lilac | 淡紫 | `#E8E0FF` | `#6B4CE6` |
| peach | 暖橙 | `#FFE8D6` | `#E07A2F` |
| forest | 松林绿 | `#DCF5E3` | `#1F8A4C` |
| navy | 深空蓝 | `#0B1B33` | `#5B8CFF` |
| ink | 墨黑 | `#14161A` | `#9AA3AF` |

### 通知栏怎么"跟着一起换"

- `setColor(当前配色的强调色)` —— 小图标与标题都会被它染色；
- `setLargeIcon(当前配色的桌面图标)` —— 通知右侧那张方图就是桌面图标那张。
  只用 setColor 用户其实看不出"图变了"，加上大图才叫真的换了。

### 两个坑

1. **绝不能出现"一个都没启用"的空档** —— 那会让桌面图标**直接消失**。
   所以顺序必须是：**先启用新的、再禁用旧的**。
2. **通知的颜色是"构建那一刻"定下来的。** 切完配色不催服务重建通知，
   通知栏里那条会一直挂着旧颜色 —— 看起来就像没生效。
   （第一版就是这样，实测发现颜色没变才补上的。）

### 实测

| 检查 | 结果 |
|---|---|
| 桌面入口组件 | `.IconWhite` → `.IconNavy` → `.IconInk` → 复原 `.IconWhite` |
| 通知强调色 | `0xff2f6bff` → `0xff9aa3af`（墨黑）→ 复原 |
| 桌面截图 | 图标底色确实跟着变了 |
| App 有没有被重启 | 没有（`DONT_KILL_APP` 生效，切换是瞬时的） |
| 启动时对账 | `IconSwitcher.reconcile()` 每次启动核对组件状态与设置是否一致（用户清数据/升级时会被顶回默认） |

> **平台限制（说清楚）**：改的是**桌面快捷方式**的图标。系统「应用信息」页
> 和"最近任务"卡片用的是 `<application>` 的图标，那个换不了 ——
> 所以那两处仍是默认图标，这是 Android 的设计，不是实现缺陷。

入口：DSH 设置 →「桌面图标（本机）」；agent 也能用 `phone icon`（`/icon?op=list|set`）。

## v0.1.18

**内核升级**：检测到旧版本 → 提示 → 一键升级。
这一版发布前已经**在本机实战升级过一次**（0.1.5-rc.3 → 0.2.0-rc.2）。

### 为什么需要它

App 装容器时执行的是 `npm install -g @deepseek-ai/dsh`（**不锁版本**）。
于是"装完那一刻是哪版，就永远停在哪版" —— 上游发新版，用户完全不知道，
只能卸载重装。这一版补上检测 + 一键升级。

### 检测怎么做的

| 要读的东西 | 从哪读 | 为什么 |
|---|---|---|
| 已装版本 | **直接读 rootfs 里的 `package.json`** | 不用起容器，几毫秒出结果。起一次 proot 要几百毫秒到几秒，检测不该那么贵 |
| 最新版本 | npm registry 的 `-/package/@deepseek-ai%2Fdsh/dist-tags` | 这个端点只回三个标签（latest/next/alpha），比拉整包文档小得多；带 6 小时缓存 |

版本比大小按 semver 的规矩：**带预发布后缀的算更小**
（否则 `0.2.0-rc.2` 会被判成大于 `0.2.0`，那就永远"有更新"）。

界面上把 **next / latest 两个通道都摆出来**，默认跟最新 ——
让用户看得见自己装的是 pre-release 还是稳定标签，而不是我们替他决定"最新就是最好"。

### 一键升级怎么做的

就一条：容器里 `npm install -g @deepseek-ai/dsh@<版本>`。但有两个坑：

1. **必须异步。** 升级要 2~8 分钟，而控制桥的 HTTP 请求 25 秒就超时
   （`REQUEST_TIMEOUT_MS`）。同步跑的结果是"桥说超时、其实还在装"，比不报还糟。
   所以 `op=run` 只踢一脚就返回，进度靠 `op=status` 轮询。
2. **装完必须核对版本。** 拿 `dsh --version`（同样是直接读文件）读回来比对，
   不对就报错。"装完就当成功"是最难排查的状态。

升级成功会自动重启内核（`DshService.requestRestart()`）。

### 实战结果（本机真实升级）

| 步骤 | 结果 |
|---|---|
| 检测 | 当前 `0.1.5-rc.3`，npm 上 `latest = next = 0.2.0-rc.2`，提示可升级 |
| 提示 | 发了「一键升级」通知（`dsh_kernel` 频道） |
| 升级 | `added 118 packages, removed 99 packages, and changed 423 packages in 2m`，`NPM_EXIT=0` |
| 核对 | `0.2.0-rc.2` ✅ |
| 升级后 App | 桥正常、WebView 正常加载、我们的注入补丁全部生效 |
| 升级后插件 | `dsh-phone`：`tools=10 registered=10 failed=[]`；`@xmanrui/dsh-im` 仍在 profile 里 |
| 数据 | 会话/附件/白名单都没动 |

### 顺带发现的 UI 变化（内核带的，不是我们改的）

0.2.0 自己的界面有两处变化，记下来备查：

- 收起态左侧多了一条**图标栏**；展开后与原版接近（新对话/工作区/会话列表/设置）。
- 部分文案变成了英文（例如模型选择那里显示 `standard`，0.1.5 是「标准模式」）——
  看起来是上游新版的 i18n 缺了对应词条，不是我们这边的问题。
- 新增了官方「插件」设置页，和我们做的插件市场功能重叠，以后可以考虑合并。

### 演练（发布前做的第一步）

先用**真实数据的副本**演练过一轮（`/root/.dsh` 复制一份、独立前缀装 0.2.0、
端口 3081 起一份），确认：启动无报错、旧会话文件 0 个被改写、
`--dump-config` 组合树里 4 个 bundle 都在、浏览器打开能看到全部 10 个旧会话。
演练产物（523 MB + 106 MB）已全部清理。

> 回退办法：容器里 `npm install -g @deepseek-ai/dsh@0.1.5-rc.3` 即可退回旧版。

## v0.1.17

三件事：**返回键不再一按就退出**、**白名单一键添加**、
以及给本地代理（CLIProxyAPI 那类）做的**容器常驻服务**。

### ① 返回键：分层返回

**问题**：App 原来**完全没有接管返回键**，于是走系统默认 = 结束 MainActivity ——
用户看到的就"按一下返回，整个界面没了"，而不是"关掉当前这一层"。

**改法**：`onBackPressed()` 先问页面（注入脚本里的 `window.__dshHandleBack`）
有没有东西可关，由内到外一层层退：

```
设置分类详情 → 设置弹窗 → 其它模态浮层（图片大图等）→ 右侧栏 → 左侧抽屉
```

全都关完了才轮到 App —— 而且**再按一次**才真退出，免得手滑一下就没了。

**实测**（设置弹窗开着时按系统返回键）：

| 操作 | 结果 |
|---|---|
| 第 1 次按返回 | 弹窗关掉，**App 仍在前台**（原来这里就退出去了） |
| 第 2 次按返回 | 仍在前台，只提示"再按一次返回退出" |
| 连按两次 | 退到桌面 ✅ |

### ② 白名单一键添加

**问题**：agent 被白名单拒绝后，用户要自己走六步 ——
设置 → 手机控制 → 应用白名单 → 在一长串应用里翻找 → 勾上 → 保存。

**改法**：被拒时顺手发一条通知：「DSH 想操作「设置」」，
带一个**「加入白名单」**按钮，点一下就把当前前台那个应用加进去并保存，
回来让 agent 重试即可。同一条通知 30 秒内不重复打扰（agent 常常会连着重试）。

另外「手机控制」页加了一个按钮：**「把「XX」加入白名单」**，
取的是"上一个不是本 App 的前台应用" —— 用户在设置页里点时，
前台其实是 App 自己，直接取当前前台只会拿到 `com.dsh.tdsh`，毫无用处。

> 边界没有放宽：这只是把"同意"从六步压成一步，**加不加仍然由用户点那一下决定**。

**实测**：切到不在白名单的「设置」→ `/ui` 返回
`不在白名单里，已拒绝（已发一条通知，点一下就能把它加入白名单）`，
`dumpsys notification` 里能看到 `dsh_whitelist` 频道那条通知，
标题 `DSH 想操作「设置」`、动作 `加入白名单`。

### ③ 容器常驻服务：给本地代理用（CLIProxyAPI 这类）

**要解决的是什么**：CLIProxyAPI 这类本地代理**必须先跑起来客户端才连得上**，
而它自己不出回答、只负责转发 + 管账号池 —— 也就是说它是**被调用方**，
没有任何"启动键"能从客户端那头按下去。在电脑上它是个常驻服务，
在手机上却变成"每次都得手动拉一次"，于是有了那个很别扭的绕法
（切到别的模型借一次请求把它唤醒，再切回来）。
解法只有一个：**让它常驻**。

**做了什么**：App 设置里新增「常驻服务（本机）」，配一条启动命令即可：

- 容器就绪后**自动拉起**；
- 每 60 秒检查一次，**挂了自动重拉**（连续失败 5 次就停手，免得白烧电）；
- **重复启动是幂等的**，不会越开越多份。

**两个关键实现细节**（都是踩出来的）：

1. **不能带 `--kill-on-exit`。** 容器命令默认带这个参数（"主命令退出时一并收掉
   残留子进程"），对一次性命令是对的，但常驻服务恰恰要反过来 ——
   带上它，`nohup ... &` 起来的服务会在启动器退出那一刻被收掉，
   表现就是"启动成功了，一秒后进程没了"。
2. **不能用"等进程结束再读输出"那套。** proot 是整棵进程树的 ptrace 监督者：
   只要后台服务还活着，启动它的那个 proot **就不会退出**。
   实测同时踩到"启动超时"和"服务其实在跑"两个矛盾现象 ——
   因为超时后的 `destroy()` 会把监督者杀掉。
   现在只等回执（STARTED / ALREADY / DIED），拿到就撒手，绝不 destroy。

还有一点：容器里的进程**能活过 App 重启**（实测 dsh web 在 force-stop 之后还在跑），
所以判断"在不在跑"不能靠内存里的 Process 句柄，否则每次启动 App 都会再拉一份、
代理立刻端口冲突。现在用**容器内的 PID 文件**（`/tmp/dsh-svc-<id>.pid` + `kill -0`），
跟 App 的生命周期完全解耦。

**实测**：

| 操作 | 结果 |
|---|---|
| 配一个 `sleep 600` 并启动 | ✅ 运行中 |
| 杀掉它 → 等 75 秒 | ✅ 看护自动重拉（日志：`看护重启 [测试常驻]（第 1 次）: 已启动`），pid 变了 |
| App 重启后再查 | ✅ 认得出它还在跑（pid 一致），**没有重复启动** |
| 再点一次"启动" | ✅ 报"本来就在跑" |

agent 也能用 `phone services` 查看/配置（`/services?op=status|add|remove|restart`）。

## v0.1.16

两件事：**启动快了一截**，以及把**麦克风到底卡在哪**钉死了。

### ① 启动时间：16.5 秒 → 10.1 秒

先说结论：**慢的不是自检，是容器**。被质疑过的那 11 项自检全跑完只要 **1.7 秒**，
真正的大头是 `dsh web` 自己启动要 **10~14 秒**。

**怎么量的**：在 App 里打点（类加载时为 t0，每个阶段写一行到 `report.txt`）——
之所以不用外部掐表，是因为这台机器上"进程到底是不是新起的"很难从外面判断
（前台服务 + 厂商保活会让测量对象飘，我量出过自相矛盾的数字）。
而 logcat 也不能用：OriginOS 会把缓冲清掉，实测整个 buffer 只剩 116 行、
我们自己的一行都不剩。所以打点**落文件**。

冷启动实测（每次都先把容器 `proot`/`node` 杀掉）：

| 里程碑 | 优化前（完整自检 + 关掉 seccomp） | 优化后（快速路径 + seccomp） |
|---|---|---|
| 界面可见 | 103 ms | 113 ms |
| 开始启动 dsh web | **1835 ms** | **114 ms** |
| dsh web 就绪 | 15840 ms | **10113 ms** |
| WebView 页面加载完成 | 16508 ms | **10500 ms 左右** |

两处改动：

**a. 快速路径：装好了就别再自检一遍。**
那 11 项探针每一项都要起一次 proot（有的还要起 node），而它们全部跑完
才会轮到启动 `dsh web`。现在只要"容器就绪 + 上次自检标记有效"就直接跳到启动，
省掉 1.7 秒。标记文件里写的是 **versionCode**，所以升级 App 后会自动完整自检一次；
手动点「重试」也会强制完整自检（用户是出问题了才点的，不能被标记糊弄过去）。

**b. 打开 proot 的 seccomp 加速。**
`Env.buildProcess()` 里原本写着 `PROOT_NO_SECCOMP=1` ——
意思是"关掉 seccomp、只用纯 ptrace"，于是**每一个系统调用**都要陷入 ptrace
再被翻译一遍；而 `dsh web` 启动要读几百个 JS 文件。去掉之后冷启动稳定在
**10.11 / 10.12 秒**（两次几乎一模一样），而关掉加速时是 12.14 秒。

> 这个值原本没有注释说明为什么设，属于早期 bring-up 时留下的防御性写法。
> 去掉后自检的 proot 全部项目仍然 PASS，proot 自己也报
> `built-in accelerators: process_vm = yes, seccomp_filter = yes`。
> 万一将来某个机型不允许 seccomp，proot 会起不来，自检的
> TEST 4 / TEST 5 会**立刻**抓到 —— 不会变成"悄悄变慢"。

### ② 麦克风：把"到底卡在哪"钉死了

B 站有位用户反馈"加载了本地语音识别插件，但 App 不申请麦克风权限"。
**申请这一步 0.1.15 已经做了**（见下），这一版把剩下那半截查清楚了。

新增诊断接口 **`phone mictest`**：在 App 进程里直接用原生 `AudioRecord` 开一次麦。

实测结果（这台 vivo / Android 16）：

| 路径 | 结果 |
|---|---|
| 原生 `AudioRecord`（16 kHz / 44.1 kHz） | ✅ **初始化成功，能读到采样** |
| WebView `getUserMedia({audio:true})` | ❌ `NotReadableError: Could not start audio source` |

也就是说：**权限没问题、App 也能开麦，卡的是 WebView/Chromium 那一层** ——
而且从日志看，Chromium **连设备都没去碰**（全程没有任何 `AudioRecord`/`AudioFlinger`
记录），是在它自己的权限判定那一步就返回了。

排查中已经**排除**的可能：权限没给（`granted=true`）、缺用户手势（用真实触摸点按钮
一样失败）、AppOps 的 foreground 限制（显式设成 `allow` 也一样）、麦克风被别的应用
占用（`dumpsys audio` 里没有）、进程缓存（重启 App 后一样）、
两边的兼容垫片（它根本不碰 `navigator.mediaDevices`）。

**这一版没能修好它。** 留给下一步的判断依据：
`phone mictest` 能一句话区分"整个 App 开不了麦"和"只有 WebView 开不了"，
换台手机跑一下就知道是不是这台机器的厂商策略问题。

### ③ 0.1.15 已经做了的麦克风权限链路（复述一下，因为它才是用户要的那步）

- 清单里声明 `RECORD_AUDIO`，**装完不会自动有**；
- 网页请求麦克风时 `onPermissionRequest` 转去要系统权限（**只放行本机回环来源**），
  拿到再 `grant` 给网页 —— 实测日志里能清楚看到
  `RECORD_AUDIO=false`（去弹框）→ `RECORD_AUDIO=true`（已授权）；
- App 里有「手机控制 → 麦克风权限」入口，按需申请。

### ④ 输入法：打完字**自动切回**了

之前为了让微信这类拦截注入的应用能打进字，App 内置了一个没有键盘的输入法
（「DSH 输入」），`phone text` 会临时把系统默认输入法切过去。
问题是**切完就留在那儿**，得靠 agent 记得执行 `phone ime restore`。
实测这不可靠 —— 一忙就忘，用户拿回手机发现自己的键盘没了。

现在打完字 **5 秒后自动切回**用户原来的输入法：

- 每次 `phone text` 都会把自动切回的计时**往后推**，
  所以连着填几个输入框不会来回切（那会让输入框反复失焦）；
- 两次打字间隔超过 5 秒才会切回去，下一次 `phone text` 会再自动切过来；
- **只在"当前默认输入法还是我们"时才还原** ——
  如果这中间用户自己把输入法换掉了，就不去抢，免得"用户刚选好又被改回去"；
- 手动 `phone ime restore` 仍然可用（会取消待执行的自动还原），但一般不需要了。

> 判定依据是**当前状态**，不是"这次走的哪条路" —— 这一点是实测踩出来的：
> `phone text` 先试无障碍，**成功就不走输入法那条路**，
> 可这时我们的输入法可能还留在系统里（上一次切换留下的），
> 于是"打字成功了"和"键盘还是我们的"同时成立，却没人去还原它，
> 用户的键盘就一直回不来。
> 现在只要"默认输入法是我们"就一定安排自动切回，
> **哪怕这次打字失败也一样** —— 失败恰恰是最容易把用户卡住的情况。

实测（QQ 搜索框，没有 Shizuku 因而切换要重新聚焦）：

| 步骤 | 默认输入法 |
|---|---|
| 起始 | `com.sohu.inputmethod.sogou.vivo/.SogouIME`（用户自己的） |
| `phone text` 后（这次提交失败） | `com.dsh.tdsh/…DshImeService`，桥状态显示"将在 5 秒后自动切回" |
| 再等 8 秒 | `com.sohu.inputmethod.sogou.vivo/.SogouIME` ✅ 自己回来了 |

`AGENTS.md` 里那条"★ 别忘了还原输入法"的硬性要求也随之删掉了 ——
这件事现在由 App 自己保证，不该再指望 agent 记得。

## v0.1.15

四件事：**图片预览能看了**、**「打开方式」真的能用了**、
**agent 能点系统那个「选择打开方式」了**、**麦克风权限能拿到了**。

### ① 图片预览：弹出来了，但什么都看不见

**现象**：点聊天里文件卡片的「打开 / 在侧边栏预览」，右侧栏确实弹出预览，
但里面看不到图 —— 用户原话是"有弹窗但是看不见"。

**根因**（实测出来的一手数据）：DSH 的文档预览是给**桌面**设计的，
图片按**原始尺寸**渲染，不做任何缩放：

```css
.JFRUHG_frame { width: max-content; min-width: 100%; padding: 8px }
.JFRUHG_image { width: auto; max-width: none; max-height: none; margin: auto }
```

于是 1080×2376 的截图在 360px 宽的面板里仍然是 **1080px 宽**：
实测 `img` 盒 `[8, -1177, 1080, 2376]`，而滚动容器 `scrollWidth=1096` vs
`clientWidth=352` —— 横向溢出三倍，只露一个角，还能左右拖。

**修法**：给预览的图片框加"缩到能看全"（宽度撑满、但不放大小图；高度按比例；
纵向仍可滚，长截图照样能往下看）：

```css
[data-sidebar-right-panel] [data-image-preview]{width:100%;min-width:0;height:auto;min-height:0}
[data-sidebar-right-panel] [data-image-preview]>img{width:auto;max-width:100%;height:auto;max-height:none}
```

**实测修后**：`img` 336×739、`scrollWidth 352 = clientWidth 352`，横向不再溢出。

> 定位用 `data-image-preview` / `data-sidebar-right-panel` 两个**稳定属性**，
> 不依赖 CSS Module 的哈希类名；也不限定窄屏 —— 平板的右侧栏一样窄，同样需要缩。

### ② 「打开方式」：以前必然失败，现在弹出系统选择器

**现象**：点文件引用或预览工具栏的「打开方式」，报
**「此主机没有可用的桌面，无法打开文件或文件夹」**。

**根因有两层**：
1. DSH 的 open-in-app 是**服务端**行为 —— 网页 POST `/open-in-app/open`，
   由**运行 dsh 的那台主机**去拉起桌面程序。手机上的"主机"就是 proot 容器，
   里面没有桌面环境，所以这个按钮在安卓上永远不可能成功。
2. 更早一层：它的交互是**两步** —— 先 `GET /open-in-app/apps` 拿"可用的桌面程序"
   列表，用户选一个才会 POST。而手机上那个列表**是空的**，
   于是菜单里一个选项都没有，点击根本走不到 launch()。

**修法**：注入脚本在**点击**这一层就接管两类按钮，直接走 App 的 JS 桥：

| 入口 | 定位方式 |
|---|---|
| 正文里的文件引用 | `button[aria-label^="在默认程序中打开 "]`，路径在同名 `title` |
| 预览工具栏的「打开方式」 | `[data-sidebar-right-panel] button[aria-label="打开方式"]`，路径在面板头部的 `[class*="_path"][title]` |

App 侧 `DshAndroid.openPath(path)` → 换成 `content://`
（targetSdk 28 直接传 `file://` 会抛 `FileUriExposedException`，必须用 FileProvider）
→ `ACTION_VIEW` + `createChooser("选择打开方式")`。
路径两种都认：手机存储的 `/sdcard/...`，以及容器内的 `/root/...`
（后者会映射回 App 私有目录里的 rootfs）。

另外还拦了一层 `window.fetch`（凡是发往 `/open-in-app/open` 的请求都改走安卓，
并回一个假的 200），作为兜底 —— DSH 以后再加新入口也自动覆盖。

**实测**：两个入口都能拉起系统选择器，窗口列表里出现
`com.android.intentresolver`，标题就是「选择打开方式」。

### ③ 白名单例外：agent 现在能点那个「选择打开方式」

**现象**：用户让 agent 操控学习通打开文件时，安卓会弹出**全屏**的
「选择打开方式」。agent 连看都看不到它，更别说点。

**根因**：那个弹窗（实测 `com.android.intentresolver`，窗口 `(0,0,1080,2376)`、
面积最大、`TYPE_APPLICATION`）**不属于任何白名单应用**，
前台判定拿到的就是它 → 白名单直接拒绝（`ERROR 500 ... 不在白名单里，已拒绝`）。
而且它全屏时会**盖掉底下应用的所有窗口** —— 所以"看看底下是谁"这招没用，
只能靠历史记录。

**修法**：三个条件**同时**成立才放行：

1. 当前前台是**选择器**（`com.android.intentresolver` / `android` / 包名含 resolver、chooser）；
2. **上一个**前台是白名单应用，且在 15 秒内（即"这弹窗是刚被白名单应用拉起来的"）；
3. 白名单非空。

边界没有实质放宽：**刻意不包含 systemui**（通知栏里能直接点权限开关），
普通第三方应用、系统设置、权限弹窗也都不在此列。

**实测**：

| 场景 | 结果 |
|---|---|
| 文件管理器（白名单）在前台 → 拉起选择器 → `/ui` | 返回完整控件树（原来是 `ERROR 500` 拒绝） |
| 同上，`/click text=微信` | `OK 已点击「微信」` |
| vivo文档（真实处理器、非选择器）在前台 | 仍然拒绝 ✓ 边界没漏 |

### ④ 麦克风：只声明，按需申请

- 清单里加 `RECORD_AUDIO`。**安装时不会授予任何东西** ——
  Android 6+ 的危险权限本来就必须运行时申请。
- WebView 侧补全 `onPermissionRequest`：网页要麦克风时先要系统权限，
  拿到再 `grant` 给网页（**只放行本机回环来源**，外部站点一律拒）。
  这个回调不实现的话，网页的音频捕获会被**静默拒绝**，用户什么都看不到。
- App 里加了「手机控制 → 麦克风权限」入口（已授予时跳系统应用详情页，方便关掉）。

**实测**（debug 版，`RECORD_AUDIO` 先 `pm revoke` 到未授予）：

| 步骤 | 证据 |
|---|---|
| 网页请求麦克风 → App 收到 | `onPermissionRequest origin=http://127.0.0.1:3080/ resources=[AUDIO_CAPTURE] RECORD_AUDIO=false` |
| App 转去要系统权限 | 同一次请求后紧跟一条 `RECORD_AUDIO=true` —— 中间那 3.5 秒就是系统授权框（本人点了允许） |
| 授权后网页拿到麦克风 | 后续请求直接 `grant` |

也就是说：**装完不会自动有麦克风；要用的时候才弹框问，用户同意后网页才用得上**，
正是想要的行为。

> ⚠️ **如实记一笔**：真正**采集音频**目前在这台机器上仍然失败，
> `getUserMedia` 报 `NotReadableError: Could not start audio source`。
> 已经排除的可能：权限没给（`granted=true`）、缺用户手势（用真实触摸点按钮一样失败）、
> AppOps 的 foreground 限制（显式设成 `allow` 也一样）、麦克风被别的应用占用（`dumpsys audio` 里没有）、
> 授权前进程缓存（重启 App 后一样）。
> 看起来卡在厂商音频策略那一层，**本版没有解决**。
> 权限链路的兼容性已经就位，等以后有语音插件时再继续查。

### ⑤ 新增诊断接口 `phone windows`

排查上面那些"看不见的系统弹窗"时，最缺的就是"现在到底有哪些窗口"。
新增 `phone windows`：列出每个窗口的包名 / 类型 / 区域 / 面积 / 根节点是否可读 / 类名 / 标题。

它**刻意不套白名单** —— 它只输出窗口元信息（不含任何控件文本），
而"白名单把系统弹窗误判成前台应用"这种故障，恰恰只有在被拒的那一刻看窗口列表才能定位。

## v0.1.14

这一版只改一件事：**侧边栏的会话条目改成「两次点击」**，
让每条会话右侧的「归档 / 重命名 / 分叉」终于点得到。

### 问题：想归档，就得先被迫切走一次会话

根因在 DSH 的 DOM 结构里 —— 「…」是**嵌在整行里面**的：

```
<div role="treeitem" onClick={onOpen}>        ← 整行都在"进会话"
  <span slot/><span title/><span time>3小时</span>
  <span rowActions><button>…</button></span>   ← 「…」在行内部
</div>
```

而 `rowActions` 的原生样式是 `display:none`，只有 `:hover` 或菜单已打开时
才 `display:inline-flex`，同时把右边的相对时间藏掉。

手机上就出现了死结：`touchstart` 那一刻浏览器才把 `:hover` 打到行上、「…」这时才出现，
**但 click 的落点在 touchstart 就已经定成了「行」**。
于是"让「…」出现"和"点「…」"永远是同一次点击 —— 用户想归档，就只能先被迫切走一次会话。

> 排查时踩的坑：一开始用 `Input.dispatchMouseEvent` 复现，怎么都复现不出来 ——
> 鼠标事件会先 `mouseMoved` 把 `:hover` 打上，click 的落点直接就落在「…」上了。
> **这个 bug 只在触摸下成立**，所以新增了 `tools/touch.mjs`，用
> `Input.dispatchTouchEvent` 派发真实触摸事件来验证。

### 改法

| 操作 | 行为 |
|---|---|
| 第 1 次点会话行 | 只把这一行的「…」亮出来，**不切换** |
| 第 2 次点同一行 | 正常切换会话（抽屉照旧自动收起） |
| 点「…」那一小块 | 只开菜单，**永远不切换** |

实现是在 `document` **捕获阶段**截住 click：命中会话行、且是"第一次"时，
给行打上 `data-dsh-armed` 并 `stopPropagation()`。
React 的事件委托挂在根容器上，所以这次 click 根本到不了 React，行的 `onOpen` 不会被调用。
（`stopPropagation` 拦不住**同一个节点**上的其它监听器，所以"点会话就收起抽屉"
那个监听器仍然看得到 `__dshConsumed` 标记，据此跳过收起 —— 两个监听器的
注册顺序有依赖，代码里已写明不能调换。）

样式上不依赖 hover 的粘滞行为：`data-dsh-armed` 那一行由 CSS **保证**
「…」可见、相对时间隐藏、行底色照亮，跟原生 hover 态长得一样。

**只对会话行生效**，判定条件是 `[class*="sidebarCol"] [role="treeitem"]`
**且没有 `aria-expanded`**。工作区行带 `aria-expanded`；
「新建会话」「设置」「鲸鱼按钮」压根不在 `treeitem` 里 ——
它们全部保持"单击即生效"。

### 实测（真机触摸事件，逐条确认）

| 操作 | 结果 |
|---|---|
| 点会话行（第 1 次） | 该行亮起、「…」出现、相对时间隐藏；**当前会话不变** |
| 再点同一行 | 切换会话 + 抽屉收起 |
| 点「…」 | 弹出「重命名 / 分叉会话 / 归档会话」；**当前会话不变**、抽屉不收 |
| 菜单开着时点别的行 | 菜单关闭、只亮出新行，不切换 |
| 点鲸鱼按钮 | 一次点击拉开抽屉 |
| 点「设置」 | 一次点击打开设置 |
| 点工作区行 root | 一次点击照常展开/折叠，不会被 arm |
| 收起抽屉再打开 | 上次亮着的行已经收回 |

## v0.1.13

这一版解决的是"**agent 到底能不能真的操作手机**"这件事。
之前它只能读控件树，而微信这类应用恰好把控件树屏蔽了；也不能稳定往里打字。
现在补齐了三块能力，并把手机控制做成了可扩展的插件体系。

### ① 让 agent "看得见" —— 截图能力

**根因是实测出来的**：微信对无障碍和 `uiautomator` **两条路都返回空树**
（只有 407 字节、1 个节点、`bounds=[0,0][0,0]`），但它**没有设置 `FLAG_SECURE`** ——
屏幕像素是完整可截的。所以读取这类应用只有一条路：**截图**。

两条后端自动选用：

| | 无障碍 `takeScreenshot` | 录屏 `MediaProjection` |
|---|---|---|
| 额外授权 | **不需要**（无障碍开着就行） | 要弹一次"录屏"确认 |
| 无障碍被关掉时 | 失效 | **照样能用** |

配上支持图片输入的模型（V4.1 Flash 就支持），截图经 `read_image` 进入模型视野，
agent 就能"看到"微信里的聊天列表、未读角标。

> 踩到的坑：Android 15/16 的录屏授权框**默认选中的是「共享一个应用」**，
> 不改成「共享整个屏幕」就只能截那一个应用。现在授权前会先提示。

**截图受白名单限制** —— 屏幕上有聊天记录、验证码，比点击更敏感。
前台应用不在白名单里时一律拒绝，跟读界面同一条边界。

### ② 让 agent "打得进字" —— 内置输入法

微信**拦截**两种常见注入方式，实测都进不去：

| 方式 | 微信里的结果 |
|---|---|
| 无障碍 `ACTION_SET_TEXT` | ❌ 被忽略 |
| shell `input text` | ❌ 同样进不去 |

但**输入法是系统认可的合法输入通道**，微信没法拦（否则真实用户的输入法也会被挡）。
`phone text` 现在会自动先试无障碍、失败就切到内置输入法。

**端到端实测**：注入后微信输入框里出现文字，而且**微信把「发送」按钮显示出来了**
—— 说明它把这段文字当成了合法输入。

> 关键技术点：只写 `Settings.Secure.DEFAULT_INPUT_METHOD` **不会让系统重新绑定输入法**，
> 服务起不来、`commitText` 无处可发。必须走官方的 `ime set` 命令
> （和桌面端 ADBKeyboard 的做法一致）。这正是"光改设置"失败的原因。

**安全兜底**：输入法界面上有「切回我的输入法」按钮，
AGENTS.md 里也把 `phone ime restore` 写成硬性要求 ——
否则用户会困在一个**没有键盘**的输入法里，连字都打不出来。

### ③ 手机能力插件化（随 APK 自带、自动安装）

`phone` 能力从"一个 CLI + 说明书"升级成**真正的 DSH 插件 bundle**，
随 APK 附带、首次启动自动装进 profile：

```
phone_status  phone_screenshot  phone_ui      phone_tap     phone_click
phone_swipe   phone_text        phone_key     phone_open    phone_ime
```

好处：这些工具直接出现在模型的工具列表里，带参数 schema、带错误说明，
不再需要 agent 先读 AGENTS.md 才知道有这么个东西。

> 插件会**自检并写一份结果**（`/sdcard/.dsh-phone/plugin-loaded.txt`），
> 而不是靠"dsh 没崩"来推断它生效了 ——
> 本项目在"加载了 ≠ 使用了"上栽过一次（垫片注入漏变量那次），不想再假设。
> 实测：`tools=10 registered=10 failed=[]`。

> 为了让插件市场能装**任意** npm 插件，容器里补装了 pnpm
> （`dsh plugin add` 内部要用它）。我们自己的插件零依赖，所以是离线解包的，
> 不依赖 pnpm。

### ④ 修复：安卓系统应用的工具栏"看不到、也点不动"

**现象**：agent 能读到系统「设置」的列表，却**看不到也用不了最上面那一排**
（标题、搜索框）。而人手动打开时那排明明就在。

**实测对比**：

| | 顶部工具栏 |
|---|---|
| `uiautomator` | `y=212 "设置"`、`y=373 "搜索设置项"` |
| 修之前我们的 `phone ui` | **第一条从 y=522 开始 —— 上面整排不存在** |

**原因**：系统应用把工具栏放在**独立窗口**里，而我们一直只读
`getRootInActiveWindow()`（当前**活动窗口**的根节点）。

修法分三处，缺一不可：

1. 开 `flagRetrieveInteractiveWindows`，用 `getWindows()` 逐个窗口渲染合并；
2. 前台判断改成**按屏幕面积取窗口** —— 原先依赖 `isFocused()`/`isActive()`，
   而 vivo 上 systemui 的浮层也会被标成 focused，导致前台被判成
   `com.android.systemui`，**所有操作被白名单拒掉，看起来却像"白名单配错了"**；
3. `ACTION_CLICK` 对**非活动窗口**的节点一律返回 false，
   所以加了**手势点击退路**（手势走输入系统，与窗口归属无关）。

**实测**：`phone ui` 能看到 `[42] ViewGroup "设置"` 和
`[44] LinearLayout "搜索设置项" (60,354,1019,450) 可点`；
`phone click "搜索设置项"` 成功，**截图确认设置搜索页真的打开了**。

> ⚠️ 顺带修掉一个**自己引入的卡死源**：`getWindows()` / `getRoot()` 都是同步 IPC，
> 我一开始把它们直接放在请求线程上跑，结果**整个控制桥卡死**。
> 加了 800ms 有界等待 + 1 秒缓存后，连续 3 次 `/ui` 都是 82~119 ms。

### ⑤ 插件市场

**DSH 设置 → 🧩 插件市场（本机）**：搜索 npm 上带 `dsh-plugin` 标签的插件、一键安装。

- 搜索直接问 npm registry（这正是 DSH 官方的插件发现机制），当前有 **6270+** 个包；
- 已装的显示 **✅已装** 并提供卸载；
- 装完提示重启 DSH 生效；
- 安装前**强制弹确认框**，明说"插件是第三方代码，装上会在你手机里运行"——
  这个信任判断不替用户做。

实测：`op=search` / `op=add`（真实装上 `dshmarket`，pnpm 5 秒完成）/ `op=remove` 全部通过。

### 界面调整

- **设置页的本机入口改成原生观感，去掉 emoji。**

  之前这四个入口**永远是高亮态、颜色和原生项不一致**。根因很具体：
  注入时用 `navList.querySelector('button')` 当模板 —— 那是**第一个**按钮，
  而它正是当前选中的那一项，className 里带着 `VOzbGW_active`。
  四个入口全都继承了这个"选中"样式（实测 `bg=rgb(67,69,74)`，
  而未选中的原生项是透明的）。

  现在改为**取一个未选中的原生按钮当模板**（拿不到就把 `active` 那一段剥掉），
  并去掉标签里的 emoji。实测四个入口的 class、背景、圆角、高度与原生未选中项完全一致：

  ```
  [1] 模型              cls="VOzbGW_navCell"  bg=rgba(0,0,0,0)
  [4] API Key（本机）    cls="VOzbGW_navCell"  bg=rgba(0,0,0,0)
  [7] 插件市场（本机）   cls="VOzbGW_navCell"  bg=rgba(0,0,0,0)
  ```

- **点本机入口不再"进去转一圈、退出掉回原生设置分类"。**

  因为这些入口不是 DSH 自己的分类，点它们不会改变弹窗的"当前分类"。
  本机页面抢走前台再交还时，弹窗可能已经落到某个原生分类的内容页上。

  修法：点这些入口时**记住"待返回"**，从本机页面回来（`visibilitychange`
  变回 visible）时把弹窗恢复到**分类列表**这一层（`data-dsh-view=list`）。

  > 我一开始想的是"干脆先把设置弹窗关掉再打开本机页面"——**那是错的**，
  > 而且我没验证就动手了。关掉之后从本机页面返回，人落在"侧边栏还开着的
  > 对话页"，比原来更迷失。用户当场指出：**不要把设置页关掉**。
  > 现在的行为是：弹窗留着，返回时回到分类列表。
  >
  > 实测：点入口 → `AppControlActivity`；返回 → 弹窗仍在（`dialogs=1`）、
  > 停在 `view=list`、9 个分类项都在。

- **白名单独立成整屏页面**：原来它和一堆开关挤在同一页，应用列表被压成一小条。
  现在列表占满剩余空间、勾选行更高、顶部实时显示「已选 N / 共 M」。
- **插件市场从「手机控制」里挪出来**，成为设置里的独立入口。
- 设置页入口调整为：API Key（本机）/ 手机控制（本机）/
  应用白名单（本机）/ 插件市场（本机）。
- 「手机控制」页只剩授权与开关，并显示当前白名单内容
  （如「应用白名单：已选 3 个（微信、QQ、学习通）」）。
- 本机页面的标题、按钮、状态文案统一去掉 emoji，改用「已开启 / 未开启 /
  已关闭」这类明确措辞。

### 其他修复

- **修掉一个崩溃**：`AppControlActivity` 里 `TextView tip = new TextView(this)`
  声明成了**局部变量**，把同名字段遮住，导致 `refreshStatus()` 里
  `tip.setText()` NPE —— 表现是"一打开手机控制就闪退回桌面"。
- **工作区里的 `AGENTS.md` 过去永不更新**（"已存在就不覆盖"），
  能力升级了说明书却没升级，老用户会看到过时的用法。
  现在只覆盖**我们自己写的那份**（靠固定标题识别），用户改过的不碰。
- **输入法还原的两个 bug**：还原时只写设置（同样不会重新绑定）；
  以及还原失败还把记录删了（用户再也没法一键切回）。

版本 `versionCode 14 / versionName 0.1.13`。

---

## v0.1.12

### 去掉了自动修复的次数上限（这个上限本来就不该有）

**之前的行为**：看门狗在 60 秒内修满 10 次，就会**暂停 60 秒**再继续。

**现在**：**没有上限**，无论被关多少次都会继续补回。

当初加这个退避，理由是"怕和病态 ROM 无限对打费电"。但那是个错的取舍：

- 它会让守护**在最需要的时候自己停手** —— 恰恰是系统疯狂关权限的时候；
- 而且停得**悄无声息**，用户只会看到权限又没了，还以为是功能坏了；
- 真要限制，那是用户去关「无障碍自动守护」开关的事，不该由代码替他决定。

现在只保留**记录**：如果一分钟内被关了 30 次以上，会在日志里记一条
"系统在反复关它，仍会继续补回"，**但绝不停手**。

**实测**：连续快速清零 **25 次，25 次全部在 0.3 秒内恢复**
（旧版会在第 11 次起停下 60 秒）。

### 分享包里附带 Shizuku 安装包 + 完整授权教程

用户反馈"想要不用电脑的办法，但自己去网上找 Shizuku 心里没底"。这一版：

- **`分享/Shizuku授权教程.md`** —— 从"为什么要这一步"讲到常见问题，
  覆盖三种启动方式（无线调试 / 连电脑 / root），带真实截图；
  并且**开头就写明"任何 APK 都不可能自带最高权限"**，不含糊其辞。
- **`分享/shizuku/`** —— 附 Shizuku 13.6.0 官方安装包、Apache-2.0 许可证原文、
  以及**来源与校验说明**（SHA-256 + 官方字节数 + 下载方式）。

关于附带的安装包，有一点必须说清楚：**它运行起来持有 shell 级权限**，
所以教程里明确写了"不放心就别用我们这份，去官方下载后用校验值核对"。
再分发 Shizuku 的依据是它的 Apache-2.0 许可（已随包附上许可证原文与署名）。

> 打包时的一个实际问题：本机网络连不上 GitHub 的下载域名。
> 做法是**同时从三个互相独立的镜像下载，逐一比对 SHA-256 与 GitHub API 公布的字节数** ——
> 三者完全一致（2571773 字节），再校验包名、版本号与签名者 `CN=Rikka`。

版本 `versionCode 13 / versionName 0.1.12`。

---

## v0.1.11

### 「直接命令」后端：不依赖无障碍也能操作手机（用户在设置里自己选）

上一版把无障碍做成了"被关掉会自动补回来"，但它终究还是依赖无障碍这个开关。
这一版加第二条路：**让 shell 直接干活**，彻底绕开无障碍。

在 DSH 设置 →「📱 手机控制」里多了一个开关：**「用直接命令操作（Shizuku）」**。

| | 无障碍服务（默认） | 直接命令（Shizuku） |
|---|---|---|
| 读界面 | 快（毫秒级） | **慢**（每次跑一遍 `uiautomator dump`，秒级） |
| 输中文 | 支持 | **不支持**（系统 `input text` 只认 ASCII） |
| 被厂商关掉 | 会（本 App 自动补回） | **不受影响** |

**这两条路的取舍没法替用户决定**，所以做成了开关，默认仍是无障碍。

**白名单边界原样保留**：每个动作前先用 shell 问出前台包名，不在白名单里直接拒绝。
抽出了一个共用的 `resolveAllowed()`，保证两条后端对"什么算白名单内的应用"判断完全一致
—— 否则等于给 shell 这条路开了个后门。

**实测（真机，Shizuku 以 shell 身份运行）**

| 项目 | 结果 |
|---|---|
| `/status` 报告后端与身份 | ✅ `直接命令（Shizuku）`，身份 shell |
| 读界面 | ✅ 出完整界面树（学习通 65 KB / 上百个节点） |
| 按文字点击 | ✅ `OK 已点击「首页」(540,186)` |
| 坐标点击 / 返回键 | ✅ |
| 切到白名单外的「设置」再读界面 | ✅ **被拒绝**：`当前前台应用 [com.android.settings] 不在白名单里` |
| 打开白名单外的包 | ✅ **被拒绝** |

### Shizuku 那条路真机验证通过（上一版遗留的"未验证"）

上一版标注了"Shizuku 的 UserService 执行路径尚未在有 Shizuku 的真机上验证过"。
这一版把它补齐了，**端到端跑通**：

1. 先用 `pm revoke` 把 `WRITE_SECURE_SETTINGS` 拿掉，制造"未授权"状态；
2. 在 App 里点「⚡ 用 Shizuku 授权」→ Shizuku 弹出授权窗 → 允许；
3. App 通过 `bindUserService` 把 `ShellUserService` 以 shell 身份拉起来，执行
   `pm grant com.dsh.tdsh android.permission.WRITE_SECURE_SETTINGS`；
4. `dumpsys package` 确认 **`granted=true`** —— **全程没有用电脑**。

顺带验证：授权后自愈功能恢复正常，连续 3 次清零都在约 350 ms 内补回。

### 修掉的三个真实缺陷（都是"静默失败"型）

1. **读到了上一位用户留下的旧文件。**
   `uiautomator dump` 失败时文件根本不会更新，而 `cat` 读到的还是**上一次**的旧 XML。
   旧 XML 里当然有 `<hierarchy>`，于是解析出 0 个节点，界面报"界面树是空的"，
   看起来像"目标应用屏蔽了 uiautomator" —— 实际上命令压根没跑成。
   **修法：dump 前先 `rm -f`**，让"文件不存在"把失败暴露出来。

2. **XML 声明前面多了一个换行，解析器直接罢工。**
   `echo '---XML---'` 天生带一个换行，于是 `<?xml ... ?>` 不再是文档的第一个字符。
   XML 规范要求声明必须在最开头，KXmlParser 抛
   `Unexpected token @2:1`，一个节点都解析不出来 —— 又一次伪装成"应用屏蔽了 uiautomator"。
   **修法：从 `<?xml` / `<hierarchy` 处切开再解析。**

3. **前台包名判断在弹出窗口时会判错。**
   一开始只用 `dumpsys window | grep mCurrentFocus`。目标应用弹出 `PopupWindow` 时，
   焦点窗口变成 `Window{com.chaoxing.mobile: parentWindow@... u0 PopupWindow:...}` ——
   这种形式里包名后面**没有斜杠**，正则匹配不到，反而匹配到列表里另一条属于我们自己 App
   的记录，于是**一次合法操作被白名单拒了**。
   **修法：首选 `topResumedActivity`**（指向正在 resume 的 Activity，不因弹窗/输入法漂移），
   `mCurrentFocus` 降级为退路，并校验结果像不像包名（含点、且全小写）。

> 三个缺陷有一个共同点：**都表现为"取不到界面"**，而真实原因分别是旧文件、换行、正则。
> 这正是为什么这一版把 `ShellControl` 的错误路径全部改成"把现场信息原样带出来"，
> 而不是返回一句笼统的失败。这个项目已经在"静默失败"上栽过好几次了。

### 说明：WeChat / QQ 读不出来

实测微信的界面树对 `uiautomator` 是**空的**（407 字节，根节点 `bounds=[0,0][0,0]`），
换成系统设置立刻是 35 KB 的完整树；而**无障碍后端读微信同样是空的**。
也就是说微信自己屏蔽了这两条读取路径，不是本 App 的实现问题。
需要在微信/QQ 上做自动化的话，这两条路目前都不通。

版本 `versionCode 12 / versionName 0.1.11`。

---

## v0.1.10

### 无障碍权限不再被厂商偷偷关掉（「无障碍守护」）

**现象**：vivo / iQOO 上，QQ、微信一切到前台，系统的无障碍总开关就被自动置 0，
DSH 的手机控制能力随机失效，只能反复手动去设置里重开。这是厂商的反诈策略。

**它是怎么被修好的**

要自动把开关写回去，需要 `WRITE_SECURE_SETTINGS`。这个权限的 protectionLevel 是
`signature|privileged|development` —— 普通安装拿不到，但**带 `development` 标志的权限
可以用 `pm grant` 单独授予**：

```
adb shell pm grant com.dsh.tdsh android.permission.WRITE_SECURE_SETTINGS
```

关键在于**授权结果是持久化的**（写进 packages.xml，重启手机、覆盖更新 App 都不会掉），
所以只需要做一次。这正是"懒人版"能成立的形态：一次动作，之后 App 自己维护自己。

拿到之后，App 内置的看门狗会在开关被关掉时把它写回去：

- **事件驱动**：无障碍服务被解绑的瞬间就有回调，立刻处理（这是厂商杀权限时最快的信号）；
- **轮询兜底**：每 3 秒读一次设置，覆盖"只改设置不解绑"的 ROM；
- **只追加自己**：名单里别人开的无障碍服务一概不动 —— 替用户复活他可能故意关掉的服务是越权；
- **可关**：设置页有明确的「无障碍自动守护」开关，关掉后本 App 不再碰无障碍设置，
  否则用户去系统里关权限、3 秒后被默默开回来，那就是流氓行为；
- **退避**：60 秒内反复被改掉 10 次以上就暂停 60 秒，不和 ROM 死磕耗电。

**实测（在真机上，用 adb 模拟厂商把开关清零）**

| 项目 | 结果 |
|---|---|
| 连续 5 次清零 | 5/5 自动恢复 |
| 恢复耗时 | 约 **350 毫秒**（含 adb 往返开销） |
| App 在后台时 | 照样恢复（守护跑在前台服务里） |
| 计数持久化 | 跨覆盖安装保留（6 → 10） |

> 修的过程中发现一个真实的延迟缺陷：最初 `nudge()` 只是置了个标志位，
> 而循环还在 `Thread.sleep(3000)` 里 —— 所谓"立刻检查"其实是"等这次休眠睡完"，
> 实测最坏要 4 秒才补回来。改成 `wait/notify` 唤醒后降到 350 毫秒。

### 接入 Shizuku：让没有电脑的用户也能完成那次授权

上面那条 `pm grant` 需要有电脑。没有电脑的用户现在可以走 Shizuku ——
它以 shell（uid 2000）身份替我们跑这条命令。设置页 →「📱 手机控制」→「⚡ 用 Shizuku 授权」。

- 依赖 `dev.rikka.shizuku:api` + `provider`（13.1.5），manifest 里注册 `ShizukuProvider`；
- 执行命令走官方推荐的 **UserService**：我们的 `ShellUserService` 被 Shizuku 以 shell 身份
  在独立进程里拉起来 —— 因为 Shizuku API 13.1.5 里 `Shizuku.newProcess()` 已经是 **private**
  （API 14 计划删除），客户端根本调不到；
- 没装 Shizuku 的手机上，整个 `ShizukuBridge` 静默降级：按钮照常可点，
  弹出的是"去哪装、怎么启动"的说明，不会崩溃、不会报错。

**关于「APK 自带 Shizuku 最高权限」** —— 做不到，而且不是实现问题。
Shizuku 的权限来自 ADB 或 root，是**从应用外面拿进来的**；官方开发文档明确要求
"引导用户先安装 Shizuku 或 Sui"。如果 APK 能给自己发这个权限，那它就是个通用提权漏洞。
我们能做的是把这一步压到最省事：装一次 Shizuku、点一下允许，之后永久有效。

> ⚠️ 诚实标注：Shizuku 那条路径（UserService 执行命令）**尚未在有 Shizuku 的真机上验证过**，
> 因为测试机上没装 Shizuku。降级路径已验证；拿到 Shizuku 环境后会补测。

### 顺带

- `android.useAndroidX` 打开（Shizuku 依赖 androidx.annotation；本应用自身仍不使用任何 UI 库）。
- AGP 8 起 aidl 默认关闭，显式打开 `buildFeatures { aidl true }`。

版本 `versionCode 11 / versionName 0.1.10`。

---

## v0.1.9

### 修复：平板/老 WebView 上"进了界面却用不了"（未连接、工作区列表空转）

有平板用户能打开界面，但工作区一直转圈、连不上，报
`AbortSignal.any is not a function`。

**根因**：不是一个平板专属的 bug，而是一个**所有人都中招、只有老机器才看得出来**的问题。

`AbortSignal.any` 要 Chrome 116+ 才有（`structuredClone` 98+、`Iterator` 122+）。
DSH 的 Web 客户端用这些新 API 兜住了"取消请求"这条公共路径，
于是 **WebView 版本低于 116 的机器**上，凡是要发请求的地方都会卡死：
工作区列表永远停在"正在加载工作区…"，连接状态永远"未连接"。

同一个根因，两个看起来毫不相干的症状。

**这次修掉了两层问题：**

1. **垫片（`webview-shim.js`）以前根本没被注入。**

   项目里早就写好了兼容垫片，`MainActivity` 也把它读进了变量，
   但注入语句在一次改动中被写成只注入调试用的删除器，
   `webCompatShim` 被漏掉了 —— 也就是说**这个文件从来没进过页面**，
   老机器照旧报错。

   现在两个变量会拼在一起注入；正式构建里删除器是空串，
   等价于"只注入垫片"。

2. **补齐了 `AbortSignal.any` / `AbortSignal.timeout` /
   `AbortSignal.prototype.throwIfAborted` / `structuredClone`。**

   垫片一次性覆盖到 Chrome 116 这一档，凡是 WebView ≥ 98
   （Android 7 以上基本都满足）的机器都能正常收发请求。

**验证方式**（在最新版 WebView 上复现老机器的故障）：

- 先用删除器把 `AbortSignal.any` / `structuredClone` 等删掉 → 复现成功：
  工作区列表停在"正在加载工作区…"，只有"添加工作区…"一项。
- 再让垫片在**同一个页面**上把删掉的 API 补回来 → 工作区 `root` 立刻出现，
  模式、权限、模型选择器全部正常，连接状态正常。

同时确认了垫片的**注入时机**够早：删除器能生效，说明注入发生在
DSH 页面脚本之前，垫片同理。

### 平板不再被"跳过"

窄屏补丁里有一句 `if (!narrow) return;`（`narrow` = 屏宽 < 700px），
本意是"平板不需要手机那套布局补丁"，实际效果却是**平板拿到了一个完全没打过补丁的 DSH**。

现在把与宽度无关的三件事拆出来无条件执行：

- **回车 = 换行**（发送只靠右下角按钮）—— 平板接外接键盘时同样适用
- **「添加工作区」对话框里的手机目录快捷入口**（手机存储 / 下载 / 相册…）
- **落地页右上角那个多余的侧边栏按钮**不再显示

仍然只在窄屏生效的：抽屉式侧边栏、设置页"列表 → 详情"单栏切换
（平板本来就是常驻侧边栏 + 双栏设置，套用会弄坏布局）。

**结论：不需要单独做一个平板安装包。** 平板的问题（老 WebView API 缺失）
跟屏幕宽度无关，同一个 APK 在手机和平板上都能用；
真正跟宽度有关的差异已经在上面按条件分开了。
少一个包就少一半的维护量和一半的"用户装错包"。

---

## v0.1.8

### 让 `npm install` 的失败**能看见原因**

有用户的手机上 `npm install -g @deepseek-ai/dsh` 直接失败，
日志里只有一行 `npm 退出码: 217` —— 一个很不常见的码，
而**没有任何 npm 自己的输出**，因此无从判断是网络、缓存损坏、还是 Node 本身有问题。

本版把这条路彻底摊开：

- **保留 npm 的最后 40 行输出**，失败时原样显示在界面上（不再是只有一行退出码）。
- **报错行实时显示**：npm 一边跑，界面上一边出现 `↳ npm error ...`，
  不用干等到最后。
- **失败自动重试 3 次**，每次之间清掉 npm 缓存与半成品；
  第 3 次改用官方源 `registry.npmjs.org`（镜像偶发缺包/损坏时可救）。
- **自动区分"Node 坏了"还是"npm 下载坏了"**：失败后额外跑一次
  `node -e "console.log('NODE_OK', ...)"`，并在界面上直接给出结论：
  - 连 `node -e` 都跑不起来 → 这台手机的容器里 Node 无法运行
  - Node 正常 → 问题在 npm 下载/解包（网络或镜像）

这样下一次遇到同类问题，屏幕上的信息就足以定位，而不是只剩一个数字。

---

## v0.1.7

### 修复：容器装好了、但 `dsh web` 起不来（一直"初始化失败"）

**现象**：所有自检全部通过（容器、Node、DSH、存储都 ✅），
但最后卡在"等待 dsh web"，4 分钟后变成**初始化失败**，
而且屏幕上**看不到任何原因**。

**原因（三个叠加）**：

1. **端口被占用时 dsh 起不来，而且会无限重启。**
   `dsh --port 3080` 撞上已有进程就绑不上端口，进程立刻退出；
   监督循环每 5 秒重启一次，于是**永远拿不到 URL**。
   3080 是个很容易撞车的端口。
2. **dsh 的输出被丢掉了。** 原来那段代码**只看 URL、其余全部忽略** ——
   所以 dsh 为什么起不来，日志里一个字都没有，只能看到"超时"。
3. **失败原因被自己擦掉了。** `onProvisionFailed` 已经往日志区写了原因，
   但紧接着的收尾代码用 `setText(...)` **整段替换**了日志区，
   于是屏幕上只剩"初始化失败"四个字。

**修复**：

- **端口自动避让**：启动前先探一遍，3080 被占就依次试 3081…3090。
  实测验证：占住 3080 后，dsh 自动改用 **3081** 并正常加载。
- **保留 dsh 输出**：前 30 行 + 任何像报错的行都写进日志；
  最近 12 行会在失败时直接显示在屏幕上。URL 匹配也放宽了
  （不再死认 `127.0.0.1`，`localhost` / `0.0.0.0` 也能识别并归一化）。
- **失败时只追加、不替换**，原因不再被擦掉。
- **失败信息更具体**：带上服务状态、实际端口、dsh 最后输出。
- **快速识别"前台服务没起来"**：20 秒内发现服务没创建就直接报
  "系统可能拦截了后台服务"，不用白等 4 分钟。
- **回到前台时自动跟随地址变化**（容器在后台重启过、token/端口变了，
  WebView 还指着旧地址会连不上，现在会自动重新加载）。

---

## v0.1.6

### 修复：部分老手机打开就报 `Failed to load plugins`

**现象**：DSH 界面起不来，整页只有一行错误：

```
HARNESS
Failed to load plugins
failed to import loader entry 0873777a
(@deepseek-ai/dsh-client-ui-sidebar-documentpreview): Iterator is not defined
```

**原因**：DSH 的 Web 客户端用了一批较新的 JS 特性，手机自带的**系统 WebView 太旧**时，
插件在**加载阶段**就抛 `ReferenceError`。`Iterator` 是 Chrome 122+ 才有的全局对象，
而报错那段插件代码是：

```js
if (typeof Iterator.prototype.join !== "function")   // ← Iterator 不存在时这一行就抛错
    Iterator.prototype.join = function (s) { return [...this].join(s); };
```

它想"缺了就补"，却忘了 `Iterator` 这个全局本身可能不存在。

**修复**：内置一个**兼容垫片**（`app/src/main/assets/webview-shim.js`），
在页面脚本执行前补齐缺失的 API。全部是**幂等的能力检测** ——
现代 WebView 上补 0 项、零开销（实测 Android 16 / WebView 138 上 `applied: []`）。

补齐清单（括号内为最低 Chrome 版本）：

| 特性 | 最低版本 |
|---|---|
| `String.prototype.replaceAll` | 85 |
| `String.prototype.at` / `Array.prototype.at` | 92 |
| `Object.hasOwn` | 93 |
| `Array.prototype.findLast` / `findLastIndex` | 97 |
| `Array.prototype.toSorted` / `toReversed` / `toSpliced` / `with` | 110 |
| `String.prototype.isWellFormed` / `toWellFormed` | 111 |
| `Object.groupBy` / `Map.groupBy` | 117 |
| `Promise.withResolvers` | 119 |
| `Array.fromAsync` | 121 |
| **`Iterator`**（含 `Iterator.from` 与迭代器辅助方法） | **122** |
| `Set.prototype` 集合运算（union/intersection/…） | 122 |
| **`URL.parse`** | **126** |

**另外**：日志里会记录 `[WebView] Chrome/<版本> · 垫片补充: [...]`。
出问题时在 App 的「设置 → 复制日志」里可以一键复制发出来。

---

## v0.1.5

### 修复：新手机首次使用会永久卡在「正在重启容器内的 DSH…」

这是最严重的一个：**别人装好后一直停在那一句话上，怎么等都没用，只能卸载重装。**

四个原因叠加：

1. **容器里的命令没有任何超时。** 首次初始化要跑
   `npm install -g @deepseek-ai/dsh`（界面自己都提示可能 5-15 分钟），
   这条命令一旦因为网络 / 容器内 DNS 卡住，`waitFor()` 会永远等下去 ——
   整个初始化线程挂死，界面就停在最后一句话上。
2. **下载只有"单次读取 60 秒"超时**，没有总时长上限；
   而且进度只写进日志文件，普通用户看不到 —— "正在下载"和"卡死"在界面上长得一模一样。
3. **初始化没有顶层异常兜底**，而且可以重复启动
   （切后台再回来会起第二个线程，两个线程同时解压 / 装 npm）。
4. **首次启动会立刻弹出 API Key 对话框**，用户一点「保存并重启」，
   容器其实还没装好 —— 界面被切成"重启中"，4 分钟超时后又**没有任何恢复入口**。

**修复**：

- 所有耗时命令加 **超时 + 心跳**：npm 25 分钟总时长 / 5 分钟无输出即判卡死；
  其它容器命令 120 秒；下载加总时长上限与停滞检测，并**在界面上显示下载进度**。
- 初始化加**顶层兜底 + 防重入**：失败一定会变成"看得见的错误"，不再静默挂死。
- 顶部新增 **「重试」**（失败时出现；**长按 = 清空容器重新初始化**）。
- 状态栏显示**已耗时**（`初始化中 03:12 · 当前步骤`），一眼区分"在跑"和"卡死"。
- 容器没装好时**不再弹阻塞式对话框**；按钮变成「保存」并提示会在启动时自动生效。
- 服务侧修了重启竞态（重启后新 token 能被正确解析）。
- 服务发现"容器未安装完成"时，回到 App 会**自动补跑初始化**。
- 新增 **「复制日志」**（设置里），出问题可以把日志直接发出来。

### 其它

- 签名增加 v3 方案，提升安装兼容性（v0.1.4 的内容）。
- 修复点「设置」时先闪一下「通用设置」详情页（v0.1.3 引入的回归）。

---

## v0.1.3

### 新增：回车 = 换行

之前按回车会**直接发送**，手机上没有 Shift 键，所以没法输入多行。
现在**回车换行，发送请点右下角的发送按钮**（Shift / Ctrl + 回车保持原样）。

### 修复：打开设置时闪一下「通用设置」详情页

设置面板刚渲染出来的那一瞬间会同时显示左右两栏，肉眼可见地"闪一下"。
改成默认就是列表态，不再依赖 JS 的执行时机。

---

## v0.1.2

- 修复**无法添加附件**：点输入框左侧的「+」现在会拉起系统文件管理器让你选文件。
- 侧边栏、设置页的动画与层级修复。
- APK 体积从 2.4 MB 降到 1.67 MB（去掉运行时用不到的 busybox）。

## v0.1.0 / v0.1.1

- 首个可安装版本：容器自检、DSH Web UI、手机文件读写、
  无障碍服务 + 白名单控制指定 App。

---

## 说明

- **v0.1.4 是内部构建**（只改了签名方案），没有对外发布，内容已并入 v0.1.5。
- 安装包仅支持 **arm64**、**Android 7.0+**。
  由于 `targetSdk` 必须固定在 28（Android 10+ 的 W^X 限制），
  **只能侧载，无法上架任何应用商店**。
