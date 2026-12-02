plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.dunxuan.douyinnocrop"
    // 与已安装平台（android-37.0）对齐。模块只用到 API 1 级别的系统接口
    // （Log / SystemClock / View 布局），compileSdk 提高不影响产物的运行要求。
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.dunxuan.douyinnocrop"
        minSdk = 28          // 抖音最低 Android 9；LSPosed 现代模块建议 ≥27
        // 保持 35 不动：模块只有 <application>（无 activity/service/provider/receiver），
        // targetSdk 的行为变更对本模块没有作用面，没必要为追新扩大变更范围。
        targetSdk = 35
        versionCode = 16
        versionName = "1.3.0"

    }

    lint {
        // 两条都是"建议性"检查，对纯 hook 模块没有实际作用面：
        // - OldTargetApi：targetSdk 刻意保持 35（模块无组件，行为变更无影响）
        // - MissingApplicationIcon：模块不是可从桌面启动的应用，不提供 launcher 图标
        disable += "OldTargetApi"
        disable += "MissingApplicationIcon"
        abortOnError = true
    }

    buildTypes {
        release {
            // 第一版关闭混淆，避免 java_init.list 类名不同步的经典坑；
            // 想瘦身时打开，并使用下方 proguard-rules.pro 中的规则。
            isMinifyEnabled = false
            // 用 debug 签名，构建完可直接安装
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            // 保证 META-INF/xposed/* 清单文件打进 APK
            merges += "META-INF/xposed/*"
        }
    }
}

dependencies {
    // 现代 Xposed API（compileOnly：只在编译期使用，不打进 APK）
    // 官方坐标：https://repo.maven.apache.org/maven2/io/github/libxposed/api/
    compileOnly("io.github.libxposed:api:102.0.0")
}
