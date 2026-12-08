# 把 plugin/ 下的插件打成 npm tarball，供 APK 内置。
#
# 为什么要有这个脚本：tarball 之前是手工打的，而"手工步骤"在这个项目里
# 已经出过事（改了 patch.js 忘了同步 assets）。打包决定产物内容，
# 必须是一条命令、可重复。
#
# 用法（仓库根目录）:
#   pwsh -File plugin\build-tgz.ps1
#
# 产出: <assets>\<包名>-<版本>.tgz                 （每个插件一个）
#       assets 优先取 <仓库根>\app\src\main\assets（标准 GitHub 仓库布局），
#       不存在再回退 <仓库根>\DshMobile\app\src\main\assets（旧的本机布局）。
# 注意: 版本号变了之后，还要同步改 Env.java 里的 PHONE_PLUGIN_TGZ /
#       PHONE_FILES_PLUGIN_TGZ —— 那是"是否已安装"的判据，
#       用它判重才能让 App 升级带动插件升级。

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

# assets 目录的两种可能布局：
#   1) 标准 GitHub 仓库布局 —— app\src\main\assets 直接在仓库根下
#   2) 旧的本机布局       —— DshMobile\app\src\main\assets
$assetsCandidates = @(
    (Join-Path $root 'app\src\main\assets'),
    (Join-Path $root 'DshMobile\app\src\main\assets')
)
$assets = $assetsCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $assets) {
    throw ("找不到 assets 目录。尝试过:`n  " + ($assetsCandidates -join "`n  ") + "`n请在仓库根目录下运行，或确认 app/src/main/assets 是否存在。")
}
Write-Host "assets: $assets"

# 每个插件：源目录 + 要打进包里的文件（相对源目录）。
# 注意 lib\client.js 是**浏览器侧**的 bundle（DSH 用 window.__ModuleLoader__ 加载），
# 它必须列在这里 —— 少了它插件装上去只有宿主侧，界面上什么都不会出现。
$plugins = @(
    @{ dir = 'dsh-phone';       files = @('package.json', 'index.js', 'cordis.patch.yml', 'README.md') },
    @{ dir = 'dsh-phone-files'; files = @('package.json', 'lib\index.js', 'lib\client.js', 'cordis.patch.yml', 'README.md') }
)

$stamped = @()
foreach ($p in $plugins) {
    $src = Join-Path $root ('plugin\' + $p.dir)
    if (-not (Test-Path $src)) { throw "缺少插件目录: $src" }
    $pkg = Get-Content (Join-Path $src 'package.json') -Raw -Encoding UTF8 | ConvertFrom-Json
    $name = $pkg.name
    $version = $pkg.version
    $file = "$name-$version.tgz"
    Write-Host "打包 $name@$version"

    # npm tarball 的约定：包内容必须放在 `package/` 目录下
    $stage = Join-Path $env:TEMP ("dshpkg-" + $p.dir + "-" + $version)
    if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }
    New-Item -ItemType Directory (Join-Path $stage 'package') -Force | Out-Null
    foreach ($f in $p.files) {
        $from = Join-Path $src $f
        if (-not (Test-Path $from)) { throw "$($p.dir) 里缺少 $f" }
        $to = Join-Path (Join-Path $stage 'package') $f
        New-Item -ItemType Directory (Split-Path $to -Parent) -Force | Out-Null
        Copy-Item $from $to -Force
    }

    # 临时 tgz 落在 TEMP 里，不要落进 plugin\ —— 那里不是 .gitignore 覆盖区，
    # 留一个未跟踪的构建产物很容易被误提交。
    $tgz = Join-Path $env:TEMP $file
    if (Test-Path $tgz) { Remove-Item $tgz -Force }
    $tarTmp = Join-Path $env:TEMP ($file + '.tar')
    $cand = @((Join-Path $env:TEMP ($file + '.libarchive.gz')), (Join-Path $env:TEMP ($file + '.node.gz')))
    foreach ($c in @($tarTmp) + $cand) { if (Test-Path $c) { Remove-Item $c -Force } }

    # tar.exe 的 -z 默认只到 gzip 级别 6。要更小就得显式抬到 9，而 level 9
    # 有两条路，实测体积并不一样（同一份 18KB tar，libarchive 压 6368 字节，
    # node 自带 zlib 压 6547 字节），所以两条都生成，取更小的那个：
    #   A) tar.exe --options gzip:compression-level=9 -czf   ← libarchive 自己压
    #   B) tar.exe -cf 出裸 tar + node zlib.gzipSync(buf,{level:9})
    # 两条都不可用（比如没有 node、这个 tar.exe 也不认 gzip 选项）才回退
    # tar.exe -czf：产物依然正确，只是回到级别 6。
    $built = @()
    & tar.exe --options gzip:compression-level=9 -czf $cand[0] -C $stage package 2>$null
    if ($LASTEXITCODE -eq 0 -and (Test-Path $cand[0])) { $built += $cand[0] }

    $node = Get-Command node -ErrorAction SilentlyContinue
    if ($node) {
        & tar.exe -cf $tarTmp -C $stage package
        if ($LASTEXITCODE -eq 0 -and (Test-Path $tarTmp)) {
            # JS 里一律用单引号：Windows PowerShell 5.1 把变量传给原生命令时
            # 会吞掉双引号，写成 require("fs") 到 node 那边就成了 require(fs)。
            $js = "const fs=require('fs'),z=require('zlib');" +
                  "const b=fs.readFileSync(process.argv[1]);" +
                  "fs.writeFileSync(process.argv[2],z.gzipSync(b,{level:9}));"
            & $node.Source -e $js $tarTmp $cand[1]
            if ($LASTEXITCODE -eq 0 -and (Test-Path $cand[1])) { $built += $cand[1] }
        }
    }

    if ($built.Count -eq 0) {
        Write-Host '  level-9 两条路都不可用，回退 tar.exe -czf（gzip 6）'
        & tar.exe -czf $tgz -C $stage package
    } else {
        $best = $built | Sort-Object { (Get-Item $_).Length } | Select-Object -First 1
        Copy-Item $best $tgz -Force
        $report = ($built | ForEach-Object { "$([System.IO.Path]::GetFileName($_))=$((Get-Item $_).Length)" }) -join ' , '
        Write-Host "  gzip level 9 候选: $report → 选用 $([System.IO.Path]::GetFileName($best))"
    }

    # staging 用的裸 tar 和落选的候选包一律清掉，别在 TEMP 里留垃圾。
    foreach ($c in @($tarTmp) + $cand) { if (Test-Path $c) { Remove-Item $c -Force } }
    if (-not (Test-Path $tgz)) { throw "打包失败: $file" }

    # 旧的同名 tgz 必须清掉：留着会被误以为仍然生效
    Get-ChildItem $assets -Filter ("$name-[0-9]*.tgz") | Where-Object { $_.Name -ne $file } | ForEach-Object {
        Write-Host "  移除旧包 $($_.Name)"
        Remove-Item $_.FullName -Force
    }
    Copy-Item $tgz (Join-Path $assets $file) -Force
    $size = (Get-Item (Join-Path $assets $file)).Length
    Write-Host "  完成: assets\$file ($size 字节)"
    $stamped += $file
}

Write-Host ''
Write-Host '别忘了确认 Env.java 里这两个常量：'
foreach ($s in $stamped) { Write-Host ('  ' + $s) }
