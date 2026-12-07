// dsh-phone —— 把安卓手机的操作能力做成 DSH 原生工具。
//
// 设计上刻意做成**薄薄一层 HTTP 客户端**：
// 真正干活的是 App 里的"手机控制桥"（127.0.0.1:3099），
// 它在 App 侧强制白名单边界，插件这边一行权限判断都不做 ——
// 也不该做，因为插件跑在容器里，改一行就能绕过自己写的检查。
// 把边界留在 App 里，是这套设计唯一安全的形态。
//
// 不使用任何第三方依赖，也不引入 @deepseek-ai/dsh-tools 的**值**导入以外的东西：
// 插件随 APK 附带、在离线容器里安装，多一个依赖就多一个装不上的理由。

import fs from 'node:fs'
import http from 'node:http'
// defineTool 不是恒等函数：它会把 execute / output.render 包装成框架认识的
// ToolDefinition。直接往 ctx.tools.register 塞普通对象是不行的 —— 实测签名是
// register(definition: ToolDefinition)，必须过这一层。
import { defineTool } from '@deepseek-ai/dsh-tools'

export const name = 'phone'
export const inject = ['tools']

/*
 * 控制桥的端口与 token 位置**不再写死**（2026-11-17）。
 *
 * 为什么要改：这套插件的目标运行时不止一种 ——
 *   · 现在：dsh 跑在 proot 容器里，token 由 App 只读绑定到 /run/dsh-phone；
 *   · 将来（原生 node，为了避开 ptrace 的 59 秒启动）：dsh 跑在 App 自己的进程域，
 *     token 直接放在 App 私有目录，容器里那个 /run 挂载点根本不存在。
 *
 * 所以改成"环境变量优先、老的固定路径兜底"：
 *   DSH_PHONE_RUN   —— token 所在目录（App 两种运行时都会显式传进来）
 *   DSH_PHONE_TOKEN —— 直接给 token 文件路径（优先级更高）
 *   DSH_PHONE_PORT  —— 控制桥端口（默认 3099）
 * 这样**同一份插件代码在两种运行时都能用**，不需要为原生路线再发一个插件版本。
 */
const PORT = Number(process.env.DSH_PHONE_PORT || 3099)
const TOKEN_FILES = (function () {
  const out = []
  if (process.env.DSH_PHONE_TOKEN) out.push(process.env.DSH_PHONE_TOKEN)
  const run = process.env.DSH_PHONE_RUN
  if (run) out.push(run.replace(/\/+$/, '') + '/token')
  // 兜底：老容器（只读绑定的 /run）与共享存储里那份
  out.push('/run/dsh-phone/token', '/sdcard/dsh/.phone-token')
  return out
})()

function readToken() {
  for (const p of TOKEN_FILES) {
    try {
      const t = fs.readFileSync(p, 'utf8').trim()
      if (t) return t
    } catch (e) { /* 试下一个 */ }
  }
  return ''
}

/** 调一次控制桥。失败时抛异常 —— DSH 会把它变成给模型看的 isError。 */
function call(apiPath, params = {}, timeoutMs = 30000) {
  const token = readToken()
  if (!token) {
    throw new Error('读不到手机控制桥的 token（App 是否在运行？）')
  }
  const qs = Object.entries({ token, ...params })
    .filter(([, v]) => v !== undefined && v !== null)
    .map(([k, v]) => encodeURIComponent(k) + '=' + encodeURIComponent(String(v)))
    .join('&')

  return new Promise((resolve, reject) => {
    const req = http.request({
      host: '127.0.0.1', port: PORT, path: apiPath + '?' + qs,
      method: 'GET', timeout: timeoutMs,
    }, (res) => {
      let body = ''
      res.setEncoding('utf8')
      res.on('data', (d) => { body += d })
      res.on('end', () => {
        if (/^ERROR/.test(body)) reject(new Error(body.trim()))
        else resolve(body)
      })
    })
    req.on('error', (e) => reject(new Error('连不上手机控制桥：' + e.message)))
    req.on('timeout', () => { req.destroy(new Error('手机控制桥响应超时')) })
    req.end()
  })
}

/** 统一构造工具：所有工具都是"调桥 → 返回文本"。 */
function bridgeTool(spec) {
  return defineTool({
    name: spec.name,
    description: spec.description,
    parameters: spec.parameters || {},
    output: {
      schema: { type: 'string' },
      render: (_args, value) => [{ type: 'text', text: String(value) }],
    },
    async execute(args) {
      return await call(spec.path, spec.map ? spec.map(args) : args)
    },
  })
}

const ALLOW_NOTE = '（受手机 App 内的应用白名单限制：前台应用不在白名单时会被拒绝）'

export function apply(ctx) {
  const tools = [
    bridgeTool({
      name: 'phone_status',
      description: '查看手机控制状态：当前前台应用、白名单、各项能力是否就绪。'
        + '操作手机前建议先调一次。',
      path: '/status',
    }),
    bridgeTool({
      name: 'phone_screenshot',
      description: '截取当前手机屏幕并存成 PNG，返回文件路径。'
        + '**微信 / QQ 这类屏蔽了控件树的应用，只能靠这个看**：'
        + '拿到路径后用 read_image 读它，图片才会进入你的视野。' + ALLOW_NOTE,
      path: '/shot',
    }),
    bridgeTool({
      name: 'phone_ui',
      description: '读取当前界面的控件树（带每个控件的屏幕坐标）。'
        + '如果只返回一行"前台应用"而后面什么都没有，说明这个应用屏蔽了控件树，'
        + '不要重试，改用 phone_screenshot。' + ALLOW_NOTE,
      path: '/ui',
    }),
    bridgeTool({
      name: 'phone_tap',
      description: '按屏幕坐标点击。坐标从 phone_ui 或 phone_screenshot 上判断。' + ALLOW_NOTE,
      parameters: {
        x: { type: 'number', required: true, description: '横坐标（像素）' },
        y: { type: 'number', required: true, description: '纵坐标（像素）' },
      },
      path: '/tap',
    }),
    bridgeTool({
      name: 'phone_click',
      description: '点击包含指定文字（或无障碍描述）的控件。比 phone_tap 稳，优先用它。'
        + '微信/QQ 读不到控件树时用不了，改用 phone_tap。' + ALLOW_NOTE,
      parameters: {
        text: { type: 'string', required: true, description: '控件上的文字，包含匹配' },
      },
      path: '/click',
    }),
    bridgeTool({
      name: 'phone_swipe',
      description: '从一点滑动到另一点。' + ALLOW_NOTE,
      parameters: {
        x1: { type: 'number', required: true },
        y1: { type: 'number', required: true },
        x2: { type: 'number', required: true },
        y2: { type: 'number', required: true },
        ms: { type: 'number', description: '滑动时长（毫秒），默认 300' },
      },
      path: '/swipe',
    }),
    bridgeTool({
      name: 'phone_text',
      description: '往当前获得焦点的输入框里输入文字。'
        + '会自动先试无障碍、失败再改用内置输入法 —— '
        + '**微信会拦截无障碍注入，只有输入法这种方式能进去**。'
        + '成功后默认输入法会变成「DSH 输入」，'
        + '干完活**必须**调用 phone_ime 的 restore 还回去。'
        + '如果报"没有获得焦点的输入框"，先 phone_tap 点一下输入框。' + ALLOW_NOTE,
      parameters: {
        value: { type: 'string', required: true, description: '要输入的文字' },
      },
      path: '/text',
    }),
    bridgeTool({
      name: 'phone_key',
      description: '发送全局按键。' + ALLOW_NOTE,
      parameters: {
        name: {
          type: 'string', required: true,
          enum: ['back', 'home', 'recents', 'notifications'],
          description: '要发送的按键',
        },
      },
      path: '/key',
    }),
    bridgeTool({
      name: 'phone_open',
      description: '启动白名单里的应用（按应用名或包名匹配）。'
        + '白名单外的应用一律拒绝 —— 这是用户设定的安全边界，不要尝试绕过。',
      parameters: {
        q: { type: 'string', required: true, description: '应用名或包名，例如「微信」或 com.tencent.mm' },
      },
      path: '/open',
    }),
    bridgeTool({
      name: 'phone_ime',
      description: '内置输入法的控制。op=status 看状态；'
        + 'op=activate 提前切过来；'
        + '**op=restore 把用户自己的输入法还回去 —— 用 phone_text 打完字后必须调这个**，'
        + '否则用户的手机会一直停在一个没有键盘的输入法上。',
      parameters: {
        op: {
          type: 'string',
          enum: ['status', 'activate', 'restore'],
          description: '要执行的操作，默认 status',
        },
      },
      path: '/ime',
    }),
  ]

  // 逐个注册，并把**结果写成一个自检文件**。
  //
  // 为什么值得多这一步：插件"装上了"和"工具真的注册成功"是两件事。
  // 这个项目已经栽过一次"加载了 ≠ 使用了"（WebView 垫片因为注入语句漏了变量，
  // 文件在仓库里却从来没生效，只在老机器上表现为故障）。
  // 所以这里留一份可读的自检结果，而不是靠"dsh 没崩"来推断。
  let ok = 0
  const failed = []
  for (const t of tools) {
    try {
      ctx.tools.register(t)
      ok++
    } catch (e) {
      failed.push(t.name + ': ' + (e && e.message ? e.message : String(e)))
    }
  }

  // 自检文件的写入**不再占用启动关键路径**（2026-12-07）。
  //
  // 为什么必须改：dsh 跑在 proot 容器里，/sdcard 背后是 Android 的 FUSE/sdcardfs，
  // 原先的 mkdirSync + writeFileSync 会在这条链上真正阻塞事件循环；而 apply()
  // 正处在插件初始化的启动关键路径上 —— 一次慢 IO 就会拖住同步的工具注册，
  // 连带拖慢后面的 server startup。自检结果只是给人看的，晚几十毫秒读没差别。
  //
  // setImmediate：把整段推迟到当前同步段（含 apply 返回、工具注册完成）之后，
  // 再走纯异步的 mkdir → writeFile。路径、内容格式、吞错行为三者全部保持原样。
  setImmediate(() => {
    fs.promises.mkdir('/sdcard/.dsh-phone', { recursive: true })
      .then(() => fs.promises.writeFile('/sdcard/.dsh-phone/plugin-loaded.txt',
        'plugin=dsh-phone\n'
        + 'time=' + new Date().toISOString() + '\n'
        + 'tools=' + tools.length + '\n'
        + 'registered=' + ok + '\n'
        + 'failed=' + JSON.stringify(failed) + '\n'
        + 'names=' + tools.map((t) => t.name).join(',') + '\n'))
      .catch(() => {
        // 写不了自检文件不该让插件失效
      })
  })
}
