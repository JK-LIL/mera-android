# Mera 活动插件

本指南适用于 Android 上受信任的内部插件开发。每个插件是一项离线活动，有自己的界面和存档。先安装支持插件的 Mera APK。在已有接口范围内开发或更新活动，不需要重新构建这个 APK；增加原生能力仍需修改宿主。

## 打包与运行 {#build-and-run}

在仓库根目录用 Python 3.9 或更新版本执行以下命令。活动不需要 npm 或前端打包器。

```sh
python3 scripts/mera/plugins/pack.py examples/mera-plugins/starlight-v1 /tmp/starlight-v1.meraplugin
python3 scripts/mera/plugins/pack.py examples/mera-plugins/starlight-v2 /tmp/starlight-v2.meraplugin
python3 scripts/mera/plugins/pack.py examples/mera-plugins/focus /tmp/focus.meraplugin
python3 scripts/mera/plugins/pack.py examples/mera-plugins/starlight-v3 /tmp/starlight-v3.meraplugin
python3 scripts/mera/plugins/pack.py examples/mera-plugins/focus-v2 /tmp/focus-v2.meraplugin
```

无需登录或配置模型就能导入并运行插件。在欢迎页点齿轮打开「设置」。未登录时，插件使用独立的本机存档。

1. 让 Android 文件选择器能找到这三个包。打开「设置 → 插件管理 → 导入插件」，选择 `starlight-v1.meraplugin`，确认「安装插件」。要体验样例的完整流程，请勾选它申请的全部权限。清单声明不等于授权。
2. 打开「设置 → 插件管理 → 活动」。在聊天里，也可以等 Mera 空闲时点她的名字进入互动页，再打开「活动」。进入「Mera Starlight」，点亮三颗星，点「完成」，用原生返回控件回到活动列表查看 Mera 的回应。重新打开，确认完成轮数显示 `1`。
3. 导入 `starlight-v2.meraplugin`，重新勾选申请的权限，确认「更新插件」。它沿用原 ID，版本号升为 `1.1.0`。在同一个 APK 中打开它：完成轮数仍为 `1`，亮星之间出现连线。再完成一轮，确认轮数为 `2`。
4. 导入 `focus.meraplugin`，授予申请的权限，再打开「Mera Focus」。即使已经安装星光活动，专注次数仍从 `0` 开始。启动 15 秒计时，试着把 Mera 切到后台暂停计时，再回到前台等计时结束。点「完成」，返回查看宿主回应。专注次数变为 `1`，星光的轮数不变。

修改活动时，复制任一示例目录，编辑 HTML、CSS 或 JS，然后提高 `manifest.json` 的 `version`。打包后重新导入，不支持热重载。只有要做一个独立活动、使用独立存档时才改 `id`。

## 在聊天里玩 {#play-from-chat}

如果 Mera APK 已支持聊天小游戏，之前导入的点亮星星（`1.0.0` 或 `1.1.0`）和专注计时（`1.0.0`）可以直接使用。聊天邀请需要插件已启用，并已授权 `storage.private` 和 `interaction.report`。查找游戏和启动时，Mera 都会核对安装包的内容。修改后的包仍可按已批准的权限从「活动」打开。

在聊天里请 Mera 玩一个已安装的游戏，从邀请卡进入全屏游戏。点游戏里的「完成」，结果就会回到原对话。想先退出时，按返回键即可回到邀请。更新了插件或撤销了所需权限后，等游戏可用时，可以请 Mera 再发一张邀请。每天仅首次完成聊天小游戏可领奖。重玩已结算的邀请和放弃均不发放金币。旧活动维持 3 金币。

### 免改宿主的活动

仅安装可信的内部活动。清单同时请求 `storage.private`、`interaction.report`、`chat.game`，声明整数 `target` 和以英文逗号分隔的 `labels`（1 到 12 个不重复的指标名，每个 1 到 14 个字母、汉字或数字）。授权页会展示名称、指标和奖励规则。三项都批准后，Mera 才能从聊天中发现该活动。更新时提高版本并重新授权，旧邀请失效，存档按原规则保留。包内容与导入记录不符时不接受。旧样例仍使用原登记规则。

聊天邀请启动后 `ready` 返回 `chat`，活动入口返回 `null`，后者仅供练习。对战活动 `target` 为 1 到 999 的获胜分。聊天中用 `interaction.report` 发送 `{"outcome":"completed","score":"3,7,4,16,2"}`。依次是难度、玩家得分、Mera 得分和清单中各指标的值，如 `最长回合,接杀次数`。难度 1/2/3，胜 6/8/10 金币，负 2/3/4 金币。任务类 `target` 为 0，前三项均填 0，完成 3 金币。每项为 1 到 7 位非负十进制整数。运行时不可指定金币或上传自由文本。宿主校验结构、当前邀请与包版本，无法独立证明游戏内操作的真实性。

点亮星星 `1.2.0`（`starlight-v3`）和专注计时 `1.1.0`（`focus-v2`）在完成事件中分别附带点亮星数和专注秒数。两个增强版沿用原活动的 ID 和存档。旧包可以上报完成或放弃。增强版按普通更新流程导入，并批准所需权限后即可在聊天中使用。

## 包格式 {#package-format}

`.meraplugin` 是根目录含 UTF-8 `manifest.json` 的 ZIP，不要将外层文件夹一起打进去。例如：

```json
{
  "id": "dev.mera.starlight",
  "name": "Mera Starlight",
  "version": "1.1.0",
  "type": "activity",
  "apiVersion": 1,
  "entry": "index.html",
  "permissions": ["storage.private", "character.mood.read", "interaction.report"],
  "saveVersion": 1
}
```

使用固定的小写反向域名 ID，最长 80 个字符。`version` 使用三段数字字符串，每段不带前导零。`entry` 指向包内的 `.html` 文件，可选的 `icon` 指向包内的 PNG、JPEG 或 WebP 图片。文件路径区分大小写，每段只用 ASCII 字母、数字、点、下划线和连字符。不要使用隐藏路径，也不要用仅大小写不同的名称。外部 CSS、JS 及其他资源随包提供，页面用相对路径引用。宿主限制包内最多 256 个条目，单文件最多 4 MiB，清单最多 16 KiB，压缩包本身和解压后的总内容均不超过 16 MiB。

`saveVersion` 默认为 `1`，兼容更新必须保持不变。更新时确保新版能读取旧存档，并提高插件版本号。打包工具会拒绝不合规的目录结构；使用相同的输入和 Python/zlib 工具链会生成相同的字节。Android 导入时会再次校验包和兼容性。

## 宿主消息桥 {#host-bridge}

设置 `window.MeraNative.onmessage`，收到消息时把 `event.data` 解析为 JSON。接好界面事件后，用 `window.MeraNative.postMessage(JSON.stringify(request))` 发请求。先发送 `{ "v": 1, "id": "1", "method": "ready", "params": {} }`，等回应后再调用其他方法。一次只发一个请求，每个请求使用不同的字符串 ID。回应包含 `v`、`id`，成功时有 `ok: true` 和 `result`，失败时有 `ok: false` 和 `error.code`。可以参考样例里的桥接代码。写入或上报失败时，不要自动重复提交。

| 权限 | 方法与返回值 |
| --- | --- |
| `storage.private` | `storage.get({})` 返回字符串或 `null`。`storage.set({value})` 和 `storage.remove({})` 成功时返回 `null`。每个插件和账号组合可存一份最长 64 KiB 的 UTF-8 字符串；需要保存结构化数据时可用 JSON。 |
| `character.mood.read` | `character.mood.read({})` 返回 `normal` 或 `happy`。如果活动不需要心情也能运行，用户未授权时可以略过。 |
| `interaction.report` | `interaction.report({outcome})` 接受 `completed` 或 `abandoned`，成功时返回 `null`。每次打开最多上报一次。从原生「活动」入口打开时，返回列表可看到 Mera 的反馈。宿主登记过的增强版会分别发送 `{outcome: "completed", starsLit: 3}` 或 `{outcome: "completed", focusSeconds: 15}`。在聊天中，由宿主校验结果、记录事件并结算金币。 |

消息桥也会发送 `{ "v": 1, "event": "pause" }` 和 `{ "v": 1, "event": "resume" }`。页面隐藏时应暂停正在运行的计时或动画。导航和返回由宿主管理。页面使用包内资源，不访问网络，不使用内联脚本。接口不提供浏览器存储、聊天、密钥、任意文件、设备、金币、背包或记忆访问。只导入来自可信来源的包。

## 管理与排查 {#manage-and-troubleshoot}

停用插件会隐藏活动入口，存档保留。卸载时可以选择保留或删除存档。损坏或不兼容的更新不会替换当前版本。更新后若在报告就绪前启动失败，宿主可恢复上一版。活动加载失败时，可用原生的「重新加载」或返回「活动」。

更新不会继承授权。无论自动还是手动回退，宿主都只恢复你曾为上一版批准的权限，主动撤销的权限不会恢复。手动回退的确认框会列出将恢复的授权；回退后仍可在「插件管理」的「权限」中调整。回退只更换插件代码，不恢复旧存档，兼容更新后取得的进度会保留。

各账号的插件数据彼此独立，也与未登录时使用的本地资料分开。退出账号时，选择保留本地数据会在这台手机上保留该账号的插件数据，选择删除本地数据则会移除。
