# 命令行传包

使用 JDK 17，在项目根目录执行。CLI 使用现有市场 API，可向华为、小米、OPPO、VIVO、荣耀提交新版本。

```bash
./gradlew runCli --args='--help'
```

## 独立 JAR

使用 JDK 17 构建包含 CLI 运行依赖的单个 JAR。

```bash
./gradlew packageCli
java -jar build/libs/xiaozhuan-cli-1.2.0.jar --help
```

将 `build/libs/xiaozhuan-cli-1.2.0.jar` 复制到其他项目，或上传到 GitHub Release。运行环境只需 Java 17，无需安装 Gradle。JAR 包含 Kotlin、网络、JSON 和 APK 解析等依赖，使用独立的依赖配置打包。

```bash
java -jar xiaozhuan-cli-1.2.0.jar publish \
  --apk-dir ./artifacts/ \
  --config ./publish-config.json \
  --notes-file ./release-notes.txt \
  --channels huawei --dry-run
```

所有命令行参数与 `runCli` 相同。移除 `--dry-run` 后上传并提交审核。

## 准备配置

复制 [配置示例](cli-config.example.json) 并修改 `applicationId`，也可以使用桌面端保存的应用 JSON（`~/.XiaoZhuan/apk/`，调试版为 `~/.XiaoZhuan/debug/apk/`）。配置中的渠道名称沿用桌面端名称，`enable` 必须为 `true`。

参数值支持原始文本，或 `env:VARIABLE_NAME` 环境变量引用。推荐使用环境变量传入密钥。配置中的其他字段沿用 `ApkConfig` 格式。

| CLI 渠道名 | 配置渠道名称 | 必填参数 |
| --- | --- | --- |
| huawei | 华为 | client_id、client_secret |
| mi | 小米 | account、publicKey、privateKey |
| oppo | OPPO | client_id、client_secret |
| vivo | VIVO | access_key、access_secret |
| honor | 荣耀 | client_id、client_secret |

小米 `publicKey` 的值为 X.509 证书文本内容，可通过多行环境变量传入。

## 渠道包目录

`--apk-dir` 支持文件和目录。传文件时，所有选中渠道使用同一个 APK。传目录时，各渠道按文件名中的标识分别选择 APK。

```text
artifacts/
  app-huawei-release.apk
  app-mi-release.apk
  app-oppo-release.apk
  app-vivo-release.apk
  app-honor-release.apk
```

```bash
java -jar xiaozhuan-cli-1.2.0.jar publish \
  --apk-dir ./artifacts \
  --config ./publish-config.json \
  --notes-file ./release-notes.txt \
  --channels huawei,mi,oppo,vivo,honor --dry-run
```

默认标识为 `HUAWEI`、`MI`、`OPPO`、`VIVO`、`HONOR`，匹配忽略大小写。可在对应渠道的 `params` 中设置 `fileNameIdentify` 为自定义文本，例如荣耀渠道包文件名含有 `honour` 时使用以下参数。

```json
{ "name": "fileNameIdentify", "value": "honour" }
```

CLI 复用桌面端的目录扫描和文件名包含匹配规则，扫描最多3层目录，并从修改时间最新的9个 APK 中匹配渠道。同一渠道匹配多个 APK 时，选择修改时间最新的文件。`fileNameIdentify` 为字面文本。

`--dry-run` 会输出每个渠道匹配到的文件路径、包名和版本。所有选中渠道的文件都完成匹配、解析和包名校验后才开始上传。缺少任一渠道包或任一包校验失败时以退出码 `2` 结束。

## 校验与提交

更新说明可用 `--notes` 直接传入文本，也可用 `--notes-file` 读取 UTF-8 文件，两个参数必须选择一个。`--notes` 原样使用传入字符串，保留其中的空格和换行，纯空白内容会校验失败。包含空格的文本请用引号包裹。

```bash
java -jar xiaozhuan-cli-1.2.0.jar publish \
  --apk-dir ./artifacts/ \
  --config ./publish-config.json \
  --notes '修复已知问题，优化使用体验' \
  --channels huawei --dry-run
```

准备 UTF-8 更新说明文件，然后先执行本地校验。

```bash
./gradlew runCli --args='publish --apk-dir ./artifacts/ --config ./publish-config.json --notes-file ./release-notes.txt --channels huawei --dry-run'
```

校验包括必填参数、环境变量、渠道、APK 解析和包名匹配。`--dry-run` 不调用市场 API，无法确认密钥有效性、账号权限或市场服务可用性。

移除 `--dry-run` 后正式上传并提交审核。

```bash
./gradlew runCli --args='publish --apk-dir ./artifacts/ --config ./publish-config.json --notes-file ./release-notes.txt --channels huawei'
```

省略 `--channels` 时使用配置中所有启用的渠道。多个渠道用逗号分隔，也支持配置中的中文名称。`--online-time` 可传未来的 Unix 毫秒时间戳，默认 `0` 表示审核通过后上线，具体行为沿用各市场实现。

CLI 在开始上传前校验所有选中渠道，随后顺序提交。某个渠道失败后继续执行剩余渠道，最终逐渠道汇总。成功表示提交审核成功。重试时通过 `--channels` 只选择失败的渠道，提交结果不明时先查看市场后台。

进程退出码为 `0` 成功、`1` 提交失败、`2` 输入校验失败。通过 Gradle 执行时，非零子进程退出码会导致 Gradle 任务失败，Gradle 自身的退出码通常为 `1`。

## GitHub Actions 接入

先将 JAR 上传到工具仓库的 GitHub Release。在业务项目的 workflow 检出业务代码、取得已签名 APK 后，增加以下 steps。将 `OWNER/REPO` 和 `v1.2.0` 替换为实际工具仓库和发布标签，并将配置及更新说明文件准备在业务项目工作目录。下载示例适用于公开仓库，私有仓库需使用有权读取该 Release 的认证方式。

```yaml
- uses: actions/setup-java@v4
  with:
    distribution: temurin
    java-version: '17'

- name: Download XiaoZhuan CLI
  run: >-
    curl --fail --location --retry 3
    'https://github.com/OWNER/REPO/releases/download/v1.2.0/xiaozhuan-cli-1.2.0.jar'
    --output xiaozhuan-cli.jar

- name: Submit APK to Huawei
  timeout-minutes: 30
  env:
    HUAWEI_CLIENT_ID: ${{ secrets.HUAWEI_CLIENT_ID }}
    HUAWEI_CLIENT_SECRET: ${{ secrets.HUAWEI_CLIENT_SECRET }}
  run: >-
    java -jar xiaozhuan-cli.jar publish
    --apk-dir ./artifacts/
    --config ./publish-config.json
    --notes-file ./release-notes.txt --channels huawei
```

CLI 以 headless 模式运行，完成后刷新日志并退出进程。GitHub Secrets 通过环境变量注入，配置文件使用对应的 `env:变量名` 引用。
