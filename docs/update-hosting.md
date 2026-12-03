# 更新源怎么放（不用建站）

## 一、本质是什么

客户端做的事情只有一件：

```
GET https://某个地址/version.json   → 读出版本号和 apkUrl
GET https://某个地址/xxx.apk        → 存成本地文件，校验 sha256，交给系统安装器
```

所以「静态更新源」= **两个文件 + 一个能匿名 HTTPS 访问的地址**。
不需要服务器程序、不需要数据库、不需要写后端接口。放上去就不会再动它。

`version.json` 长这样（`tools/release.sh` 自动生成）：

```json
{
  "versionName": "1.0.1",
  "versionCode": 10001,
  "minSupportedVersionCode": 0,
  "apkUrl": "https://…/puyuan-1.0.1.apk",
  "sha256": "e26cc60c…",
  "size": 13561923,
  "pageUrl": "",
  "notes": "- 修复…"
}
```

## 二、三条路，选一条

| 方式 | 花钱 | 国内速度 | 操作量 | 适合 |
|---|---|---|---|---|
| **GitHub Releases**（不用静态清单） | 0 | 慢，常超时 | 一条命令 | 内测、给身边几个人 |
| **GitHub Pages** 放 json + Release 放 apk | 0 | 中，json 快、apk 仍慢 | 建一次 Pages | 想省事又不想花钱 |
| **对象存储**（OSS / COS） | 每月几毛 | 快 | 建一次桶 | 全校分发 |

一个判断依据：**卡点在 APK，不在 json**。json 只有 300 字节，慢一点也就是检查更新多等两秒；
13 MB 的包如果国内下到一半断了，用户直接就放弃了。所以真要全校用，往对象存储走。

## 三、方案 A：只用 GitHub Releases

不用管静态文件，客户端直接读 Releases API。

```bash
gh auth login
gh repo create 仓库名 --public --source=. --push
# gradle.properties 里写：
#   puyuan.githubRepo=用户名/仓库名
tools/release.sh --github
```

注意：**仓库必须公开**。私有仓库的 Release 匿名读不到，客户端会一直 404。
`releases/latest` 会自动跳过 draft 和 prerelease，所以测试版挂 prerelease 就不会推给普通用户。

## 四、方案 B：GitHub Pages 放清单，Release 放包

Pages 就是「仓库里的文件自动变成一个网站」，不用装任何东西。

1. 仓库 Settings → Pages → Source 选 `main` 分支、目录选 `/docs`（或 `/root`）
2. 把 `release/version.json` 复制到 `docs/update/version.json` 并提交
3. 地址就是 `https://用户名.github.io/仓库名/update/version.json`
4. `gradle.properties` 里写 `puyuan.updateUrl=` 这个地址
5. apk 仍然放 Release，`tools/release.sh --github` 会自动把清单里的 `apkUrl` 改成 Release 直链

好处是换源只改一个 json，不用重新出包；坏处是 apk 还是从 GitHub 下。

## 五、方案 C：对象存储

阿里云 OSS / 腾讯云 COS 都行，步骤一样：

1. 建一个 Bucket，读写权限设为**公共读**
2. 把 `puyuan-x.y.z.apk` 和 `version.json` 传上去
3. `version.json` 里 `apkUrl` 填 apk 的完整 https 地址
4. `puyuan.updateUrl` 填 json 的完整地址

默认域名（如 `xxx.oss-cn-shenzhen.aliyuncs.com`）可以直接用；
换成自己的域名，国内节点需要备案，不备案就用默认域名。

## 六、四条硬约束（违反其中任何一条都会失败）

1. **必须 HTTPS**。这个包 `targetSdk = 36`，Android 默认禁止明文 HTTP，
   `network_security_config.xml` 只给教务两个域名开了白名单。
   拿自己电脑 `python -m http.server` 当更新源，release 包连不上——报
   `CLEARTEXT communication not permitted`。
2. **必须能拿到文件本身，不能是中间页**。蓝奏云、百度网盘、微云这类分享链接
   返回的是 HTML 页面，客户端下下来的是个网页而不是 APK，装不上。
   微信/QQ 传文件同理。
3. **地址要长期有效**。带签名的临时链接（OSS 私有桶的那种）几小时就过期，
   用户过两天再点更新就 404 了。
4. **清单里的 `sha256` 要和对得上**。`tools/release.sh` 会自动算，
   手工改过 apk 之后必须重算，否则客户端会拒绝安装并提示「安装包校验失败」。

## 七、放好之后怎么验证

三条命令，全过了才算配好：

```bash
# 1. 清单能取到，且是 JSON 不是 HTML
curl -s https://你的地址/version.json | head -5

# 2. 清单里的 apkUrl 能直接下到字节（看 content-length 是否接近包体）
curl -sIL "$(curl -s https://你的地址/version.json | grep -o '"apkUrl": "[^"]*"' | cut -d'"' -f4)" \
  | grep -iE "HTTP/|content-length|content-type"

# 3. 万一有跳转，确认最终 200 而不是 403/404
```

然后装一个 `puyuan.updateUrl` 指向它的包，进「我的 → 关于 → 检查更新」看结果。

## 八、关于 Gitee

仓库里已有 `.github/workflows/release-to-gitee.yml`，可以把 GitHub Release 自动镜像一份到 Gitee。
但 Gitee 的附件下载对匿名客户端可能返回 403（防盗链），要拿它当更新源得先用 `curl` 实测直链能不能下。
没验证过之前，不要把它写进 `puyuan.updateUrl`。
