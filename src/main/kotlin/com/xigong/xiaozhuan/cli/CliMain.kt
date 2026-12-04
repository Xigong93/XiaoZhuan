package com.xigong.xiaozhuan.cli

import com.xigong.xiaozhuan.AppPath
import com.xigong.xiaozhuan.channel.ChannelRegistry
import com.xigong.xiaozhuan.channel.ChannelTask
import com.xigong.xiaozhuan.channel.VersionParams
import com.xigong.xiaozhuan.config.ApkConfig
import com.xigong.xiaozhuan.log.AppLogger
import com.xigong.xiaozhuan.util.ApkInfo
import com.xigong.xiaozhuan.util.getApkInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.seconds

private val channelNames = mapOf(
    "huawei" to "华为", "xiaomi" to "小米", "oppo" to "OPPO",
    "vivo" to "VIVO", "honor" to "荣耀"
)

private val help = """
    XiaoZhuan CLI

    publish --apk-dir <file-or-directory> --config <json>
            (--notes <text> | --notes-file <file>)
            [--channels huawei,mi,oppo,vivo,honor]
            [--online-time <epoch-milliseconds>] [--dry-run]

    --apk-dir      One APK for all channels, or a directory matched by fileNameIdentify.
    --config       Existing ApkConfig JSON. Values may use env:VARIABLE_NAME.
    --notes        Use the supplied text as release notes.
    --notes-file   Read release notes from a UTF-8 file. Choose exactly one notes option.
    --channels     Defaults to all enabled channels in the config. Chinese names also work.
    --online-time  0 (default) means publish after approval. Future times use Unix milliseconds.
    --dry-run      Validate local inputs without calling market APIs.

    Exit codes: 0 success, 1 submission failed, 2 invalid input.
""".trimIndent()

fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    if (args.isEmpty() || args.toList() == listOf("--help") || args.toList() == listOf("publish", "--help")) {
        println(help)
        return
    }
    // API debug results can contain access tokens and signed upload URLs.
    System.setProperty("xiaozhuan.log.level", "INFO")
    val exitCode = try {
        runBlocking { publish(parseOptions(args)) }
    } catch (e: CancellationException) {
        System.err.println("提交已取消")
        1
    } catch (e: Exception) {
        System.err.println("输入校验失败：${e.message}")
        2
    }
    AppLogger.awaitTermination(5.seconds)
    // OkHttp and other shared desktop services can retain non-daemon threads.
    exitProcess(exitCode)
}

private fun parseOptions(args: Array<String>): Map<String, String> {
    require(args.first() == "publish") { "未知命令，请使用 --help" }
    val valueOptions = setOf("--apk-dir", "--config", "--notes", "--notes-file", "--channels", "--online-time")
    val options = linkedMapOf<String, String>()
    var index = 1
    while (index < args.size) {
        val option = args[index++]
        require(option in valueOptions || option == "--dry-run") { "未知参数：$option" }
        require(option !in options) { "重复参数：$option" }
        if (option == "--dry-run") {
            options[option] = "true"
        } else {
            require(index < args.size && !args[index].startsWith("--")) { "$option 缺少值" }
            options[option] = args[index++]
        }
    }
    for (required in listOf("--apk-dir", "--config")) {
        require(!options[required].isNullOrBlank()) { "缺少参数：$required" }
    }
    require(("--notes" in options) != ("--notes-file" in options)) {
        "请提供 --notes 或 --notes-file，且只能选择其中一个"
    }
    return options
}

private suspend fun publish(options: Map<String, String>): Int {
    val apkPath = File(options.getValue("--apk-dir"))
    require((apkPath.isFile || apkPath.isDirectory) && apkPath.canRead()) {
        "APK 文件或目录不存在或不可读：$apkPath"
    }
    val apkCandidates = if (apkPath.isDirectory) AppPath.listApk(apkPath) else emptyList()
    val configFile = readableFile(options.getValue("--config"))
    val config = try {
        requireNotNull(ApkConfig.adapter.fromJson(configFile.readText(Charsets.UTF_8)))
    } catch (e: Exception) {
        // JSON parser diagnostics may include credential values.
        throw IllegalArgumentException("配置 JSON 无效，请使用 ApkConfig 格式")
    }
    val notes = options["--notes"]
        ?: readableFile(options.getValue("--notes-file")).readText(Charsets.UTF_8).trim()
    require(notes.isNotBlank()) { "更新说明不能为空" }
    val onlineTime = options["--online-time"]?.let {
        requireNotNull(it.toLongOrNull()) { "上线时间必须是 Unix 毫秒时间戳" }
    } ?: 0L
    require(onlineTime == 0L || onlineTime > System.currentTimeMillis()) { "上线时间必须为 0 或未来时间" }
    val names = options["--channels"]?.split(',')?.map { name ->
        val trimmed = name.trim()
        channelNames[trimmed.lowercase()] ?: trimmed
    } ?: config.channels.filter { it.enable }.map { it.name }
    require(names.isNotEmpty()) { "未选择任何渠道" }
    require(names.distinct().size == names.size) { "渠道不能重复" }
    require(config.channels.map { it.name }.distinct().size == config.channels.size) { "配置中存在重复渠道" }
    val uploads = names.map { name ->
        val task = requireNotNull(ChannelRegistry.getChannel(name)) { "未知渠道：$name" }
        val channel = requireNotNull(config.getChannel(name)) { "缺少渠道配置：$name" }
        require(channel.enable) { "渠道未启用：$name" }
        require(channel.params.map { it.name }.distinct().size == channel.params.size) { "$name 存在重复参数" }
        val params = task.getParams().filter { it.name != ChannelTask.FILE_NAME_IDENTIFY }.associateWith { param ->
            val configured = channel.getParam(param.name)?.value ?: param.defaultValue.orEmpty()
            val value = if (configured.startsWith("env:")) {
                val variable = configured.removePrefix("env:")
                requireNotNull(System.getenv(variable)) { "$name/${param.name} 引用的环境变量 $variable 未设置" }
            } else {
                configured
            }
            require(value.isNotBlank()) { "$name 缺少参数 ${param.name}" }
            value
        }
        task.init(params)
        val apkFile = if (apkPath.isDirectory) {
            val identify = channel.getParam(ChannelTask.FILE_NAME_IDENTIFY)?.value ?: task.fileNameIdentify
            require(identify.isNotBlank()) { "$name 的 fileNameIdentify 不能为空" }
            requireNotNull(apkCandidates.firstOrNull { it.name.contains(identify, ignoreCase = true) }) {
                "$name 找不到文件名中包含 $identify 的 APK：$apkPath"
            }
        } else {
            apkPath
        }
        val apkInfo = getApkInfo(readableFile(apkFile.path))
        require(apkInfo.applicationId == config.applicationId) {
            "$name 的 APK 包名与配置 applicationId 不一致：${apkFile.path}"
        }
        PreparedUpload(task, apkFile, apkInfo)
    }
    for ((task, apkFile, apkInfo) in uploads) {
        println("[${task.channelName}] APK：${apkFile.path} → ${apkInfo.applicationId} ${apkInfo.versionName} (${apkInfo.versionCode})")
    }
    if ("--dry-run" in options) {
        println("本地校验通过，尚未验证市场凭据或提交审核。")
        return 0
    }

    val results = linkedMapOf<String, Boolean>()
    for ((task, apkFile, apkInfo) in uploads) {
        println("[${task.channelName}] 开始提交")
        results[task.channelName] = try {
            var lastProgress = -1
            task.performUpload(apkFile, apkInfo, VersionParams(notes, onlineTime)) { progress ->
                val bucket = progress.coerceIn(0, 100) / 10
                if (bucket != lastProgress) {
                    println("[${task.channelName}] 上传 ${bucket * 10}%")
                    lastProgress = bucket
                }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println("[${task.channelName}] 提交失败 (${e.javaClass.simpleName})")
            false
        }
    }
    for ((name, success) in results) {
        println("[$name] ${if (success) "提交审核成功" else "提交失败"}")
    }
    return if (results.values.all { it }) 0 else 1
}

private data class PreparedUpload(val task: ChannelTask, val apkFile: File, val apkInfo: ApkInfo)

private fun readableFile(path: String): File {
    val file = File(path)
    require(file.isFile && file.canRead()) { "文件不存在或不可读：$path" }
    return file
}
