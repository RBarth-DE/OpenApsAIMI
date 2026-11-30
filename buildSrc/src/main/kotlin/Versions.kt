import org.gradle.api.JavaVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

@Suppress("ConstPropertyName")
object Versions {

    // On change edit aaps-ci.yml (fork builds use AIMI suffix; base tracks upstream 4.0.0-dev-f)
    const val appVersion = "4.0.0.0-dev.RB.120926"
    const val versionCode = 1500

    const val compileSdk = 37
    // Compose 1.13 needs 37.1 or later. Set through `compileSdk { release(..) { minorApiLevel } }`,
    // the one form both the plain Android and the multiplatform library DSL have.
    const val compileSdkMinor = 1
    const val minSdk = 31
    const val targetSdk = 35
    const val wearMinSdk = 30
    const val wearTargetSdk = 30

    val javaVersion = JavaVersion.VERSION_21
    val jvmTarget = JvmTarget.JVM_21
    const val jacoco = "0.8.11"
}
