plugins {
    id("com.android.application")
}

android {
    namespace = "kr.jungdo.video"
    compileSdk = 34

    defaultConfig {
        applicationId = "kr.jungdo.video"
        minSdk = 29
        targetSdk = 34
        // 깃허브 빌드 번호(= Releases 의 vN) 를 버전 번호로 → 앱이 새 버전인지 비교할 수 있게
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "7").toInt()
        versionName = "v" + (System.getenv("GITHUB_RUN_NUMBER") ?: "7")   // 앱 정보에서 몇 번 버전인지 바로 보이게
        ndk { abiFilters += listOf("x86_64", "arm64-v8a", "armeabi-v7a") }
    }

    // 매번 같은 서명으로 만들어서 새 버전이 기존 앱 위에 바로 업데이트되게 함
    signingConfigs {
        getByName("debug") {
            storeFile = file("jungdo-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    // 12/17 사람 찾기 모델은 압축하지 않고 넣어야 바로 열려요
    androidResources { noCompress += listOf("task") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core:1.12.0")
    implementation("androidx.media3:media3-transformer:1.4.1")
    implementation("androidx.media3:media3-effect:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")
    implementation("androidx.media3:media3-exoplayer:1.4.1")   // 12/8 자르기 화면 재생기
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:pose-detection:18.0.0-beta5")   // 줄넘기 실시간 판정
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    implementation("de.sciss:jump3r:1.0.5")                          // 12/19 음원 뽑기: mp3 만들기 (자바 LAME)      // 12/17 자동 편집: 여러 사람 중 한 아이 따라가기 (무비1)
    // 앱 안 촬영 화면 (노래 틀면서 찍기)
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-video:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("androidx.activity:activity:1.8.2")
    implementation("com.google.guava:listenablefuture:1.0")
    implementation(platform("org.jetbrains.kotlin:kotlin-bom:1.8.22"))
}
