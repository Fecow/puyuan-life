import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.fengkao.timetable"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        // 自用版：applicationId 与上游 泥石 / 有梧 区分，避免覆盖安装冲突。
        // namespace 保持 com.fengkao.timetable 不动，源码包名无需重排。
        applicationId = "cn.jiege.campus"
        minSdk = 26
        targetSdk = 36
        // 版本号规则：versionCode = 主版本×10000 + 次版本×100 + 修订号。
        // 1.0.0 → 10000，1.0.1 → 10001，1.2.3 → 10203。
        // Android 只认 versionCode 判断能否覆盖安装，它不递增时装新包会被系统拒绝。
        // 发布脚本 tools/release.sh 会同时改这两行。
        versionCode = 10017
        versionName = "1.0.17"
        manifestPlaceholders["appName"] = "普院生活"

        // 自建更新源。留空则客户端跳过自动检查（手动检查会提示未配置），
        // 不会再去查上游作者的 GitHub 仓库——那是别人的版本号，会推出错的更新。
        // 用法：在 gradle.properties 里写 puyuan.updateUrl=https://你的域名/puyuan/version.json
        val updateUrl = providers.gradleProperty("puyuan.updateUrl").getOrElse("")
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")

        // GitHub Releases 更新源，格式「用户名/仓库名」，仓库必须是公开的
        // （私有仓库的 Release 匿名读不到，客户端会一直 404）。
        // 和 updateUrl 同时配置时优先走 updateUrl（国内速度更好）。
        val githubRepo = providers.gradleProperty("puyuan.githubRepo").getOrElse("")
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")

        // 内置网盘分享页：国内下 GitHub 的包基本不通，所以更新弹窗除了 GitHub
        // 还要给一条网盘路。Release 说明里写了链接就用说明里的，没写用这里的兜底。
        // 换网盘只需改 gradle.properties 的 puyuan.panUrl 再出包。
        val panUrl = providers.gradleProperty("puyuan.panUrl").getOrElse("")
        buildConfigField("String", "PAN_URL", "\"$panUrl\"")

        // 友盟统计 AppKey。优先读 local.properties（该文件不进仓库，避免公开后被人拿你的
        // AppKey 刷数据），没有才回落到 gradle.properties。留空 = 完全不启用统计。
        val umengLocal = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) runCatching { f.inputStream().use { stream -> load(stream) } }
        }
        val umengAppKey = umengLocal.getProperty("puyuan.umengAppKey")?.takeIf { it.isNotBlank() }
            ?: providers.gradleProperty("puyuan.umengAppKey").getOrElse("")
        buildConfigField("String", "UMENG_APPKEY", "\"$umengAppKey\"")

        ndk {
            // debug 保留 x86_64 以便跑模拟器；release 只发 arm64-v8a 真机包。
            // （不能和 splits.abi 同时配置，AGP 会直接报冲突，所以这里按 task 名动态选。）
            val isRelease = gradle.startParameter.taskNames.any { it.contains("Release") || it.contains("Qa") }
            abiFilters.addAll(
                if (isRelease) listOf("arm64-v8a")
                else listOf("arm64-v8a", "x86_64")
            )
        }
    }

    // 签名：正式密钥库放在项目根的 timetable-release.jks，凭据在 keystore.properties。
    // 未提供密钥时生成未签名 release，绝不使用调试签名冒充正式发布。
    signingConfigs {
        create("release") {
            val propsFile = rootProject.file(
                providers.gradleProperty("releaseSigningProperties").getOrElse("keystore.properties")
            )
            val props = Properties()
            if (propsFile.exists()) {
                propsFile.inputStream().use { props.load(it) }
            }
            val sf = props.getProperty("storeFile")?.let { p -> rootProject.file(p) }
            if (sf != null && sf.exists()) {
                storeFile = sf
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            } else {
                logger.lifecycle("未找到 release 密钥库，将生成未签名 release 包")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // 私有签名凭据只从本机文件读取；没有密钥库时保持未签名，避免打包阶段报缺 storeFile。
            signingConfigs.getByName("release").takeIf { it.storeFile != null }?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("demo") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".demo"
            matchingFallbacks += listOf("debug")
        }
        create("qa") {
            initWith(getByName("release"))
            applicationIdSuffix = ".testrepo"
            versionNameSuffix = "-test"
            manifestPlaceholders["appName"] = "普院生活 Test"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    // 注：ABI 分包（splits.abi）与 defaultConfig.ndk.abiFilters 互斥，不能并存。
    // 这里走更直接的"按 buildType 选 ABI"路线：debug 双 ABI，release 只 arm64-v8a。
    // 如果日后需要给模拟器出 release，把上面 defaultConfig.ndk 改成 isRelease 时仍含两个 ABI，
    // 并解除这行注释启用 splits + androidComponents 的 versionCode 偏移。

    // 对齐 youwu 2.0 的资源瘦身：本应用只提供中文界面，剔除依赖库携带的其他语言资源与无用元数据。
    androidResources {
        localeFilters += listOf("zh", "en")
    }
    packaging {
        resources {
            excludes += setOf(
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                "META-INF/*.version",
                "META-INF/androidx.*.version",
                "META-INF/com.google.*",
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// 旧版 Chaquopy/Python 教务直连已移除；现在使用原生 KCAS 登录与教务接口，网页导入由 WebView 完成。
// 构建不再需要 Python 3.13、vendor wheel 或 Chaquopy 的 pip 补丁脚本。

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    // 液态玻璃：SDF 折射 + 色散 + 高光（参考 QWEA0/Liquid-Glass-Android，其 Compose 版为 Kyant0/backdrop）
    implementation(libs.backdrop)
    implementation(libs.kyant.shapes)

    // 网络与序列化
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.jsoup)
    implementation(libs.quickie.bundled)
    // 洗澡页扫码仍用 zxing（来自 youwu），与洗衣/电费页的 quickie 并存
    implementation(libs.zxing.embedded)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    // 洗衣服务（整合自 Night-stars-1/wash）：接口协议、签名与支付宝支付
    implementation(libs.retrofit)
    implementation(libs.converter.gson)
    implementation(libs.alipaysdk.android)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.json.test)

    // 友盟统计（U-App）：只用来数「有多少人在用 / 日活 / 版本分布」。
    // 合规硬约束：用户同意隐私政策前只调 preInit（不采集任何信息），同意后才 init。
    // AppKey 留空时不初始化、不上报，等于完全关闭统计。
    implementation("com.umeng.umsdk:common:9.9.10")
    implementation("com.umeng.umsdk:asms:1.8.7")
    // U-APM：崩溃与 ANR 采集。接上 common 后无需额外初始化调用，混淆规则必须补齐。
    implementation("com.umeng.umsdk:apm:2.1.0")
}
