package com.example.diagnostics

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.i18n.AppLanguage
import kotlin.math.roundToInt

enum class CameraLensType { REAR, FRONT, EXTERNAL, UNKNOWN }

enum class CameraErrorCategory {
    NONE,
    NOT_READABLE_BUSY,       // NotReadableError: camera in use or system camera disabled
    NOT_ALLOWED_PERMISSION,  // NotAllowedError: missing permission or privacy toggle
    OVERCONSTRAINED,         // OverconstrainedError: requested sensor/stream constraints unsupported
    NOT_FOUND,               // NotFoundError: no matching camera hardware found
    INITIALIZATION_FAILED    // Generic hardware / initialization error
}

enum class CameraFixAction {
    RESTART_SESSION,
    RELEASE_RESOURCES,
    RETRY_REAR,
    RETRY_FRONT,
    REFRESH_DEVICES,
    CHECK_PERMISSIONS,
    CHECK_PRIVACY_ACCESS,
    OPEN_TROUBLESHOOTING,
    RUN_TEST_AGAIN
}

data class CameraHardwareInfo(
    val cameraId: String,
    val lensType: CameraLensType,
    val label: String,
    val hasFlash: Boolean,
    val megapixelsLabel: String,
    val hardwareLevelLabel: String
)

data class CameraDiagnosticState(
    val hasPermission: Boolean = false,
    val devices: List<CameraHardwareInfo> = emptyList(),
    val activeCameraId: String? = null,
    val activeLensLabel: String = "-",
    val isPreviewRunning: Boolean = false,
    val isTesting: Boolean = false,
    val errorCategory: CameraErrorCategory = CameraErrorCategory.NONE,
    val errorCodeLabel: String = "",
    val explanationBn: String = "",
    val explanationEn: String = "",
    val suggestedFixes: List<CameraFixAction> = emptyList(),
    val lastCheckMessage: String = ""
) {
    fun explanation(lang: AppLanguage): String =
        if (lang == AppLanguage.EN) explanationEn else explanationBn
}

object CameraDiagnosticEngine {
    private const val TAG = "CameraDiagEngine"

    fun hasCameraPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    fun enumerateCameras(context: Context): Pair<List<CameraHardwareInfo>, CameraErrorCategory?> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return emptyList<CameraHardwareInfo>() to CameraErrorCategory.NOT_FOUND

        return try {
            val ids = manager.cameraIdList
            if (ids.isEmpty()) {
                return emptyList<CameraHardwareInfo>() to CameraErrorCategory.NOT_FOUND
            }
            val list = ids.map { id ->
                val chars = manager.getCameraCharacteristics(id)
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                val lens = when (facing) {
                    CameraCharacteristics.LENS_FACING_BACK -> CameraLensType.REAR
                    CameraCharacteristics.LENS_FACING_FRONT -> CameraLensType.FRONT
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> CameraLensType.EXTERNAL
                    else -> CameraLensType.UNKNOWN
                }
                val flash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val pixelSize = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val mp = if (pixelSize != null) {
                    val rawMp = (pixelSize.width.toLong() * pixelSize.height.toLong()) / 1_000_000.0
                    "${(rawMp * 10.0).roundToInt() / 10.0} MP"
                } else {
                    "N/A"
                }
                val hwLevel = when (chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                    else -> "UNKNOWN"
                }
                val facingTag = when (lens) {
                    CameraLensType.REAR -> "Rear Camera #$id"
                    CameraLensType.FRONT -> "Front Camera #$id"
                    CameraLensType.EXTERNAL -> "External Camera #$id"
                    CameraLensType.UNKNOWN -> "Camera #$id"
                }
                CameraHardwareInfo(
                    cameraId = id,
                    lensType = lens,
                    label = "$facingTag ($mp • $hwLevel)",
                    hasFlash = flash,
                    megapixelsLabel = mp,
                    hardwareLevelLabel = hwLevel
                )
            }
            list to null
        } catch (e: CameraAccessException) {
            Log.e(TAG, "CameraAccessException while enumerating", e)
            emptyList<CameraHardwareInfo>() to mapCameraAccessException(e)
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException while enumerating", e)
            emptyList<CameraHardwareInfo>() to CameraErrorCategory.NOT_ALLOWED_PERMISSION
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error enumerating cameras", e)
            emptyList<CameraHardwareInfo>() to CameraErrorCategory.INITIALIZATION_FAILED
        }
    }

    fun probeCameraAvailability(context: Context, cameraId: String): Pair<Boolean, CameraErrorCategory> {
        if (!hasCameraPermission(context)) {
            return false to CameraErrorCategory.NOT_ALLOWED_PERMISSION
        }
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return false to CameraErrorCategory.NOT_FOUND

        return try {
            val chars = manager.getCameraCharacteristics(cameraId)
            val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            if (streamMap == null) {
                false to CameraErrorCategory.OVERCONSTRAINED
            } else {
                true to CameraErrorCategory.NONE
            }
        } catch (e: CameraAccessException) {
            false to mapCameraAccessException(e)
        } catch (e: SecurityException) {
            false to CameraErrorCategory.NOT_ALLOWED_PERMISSION
        } catch (e: IllegalArgumentException) {
            false to CameraErrorCategory.OVERCONSTRAINED
        } catch (e: Exception) {
            false to CameraErrorCategory.INITIALIZATION_FAILED
        }
    }

    fun mapThrowableToCategory(t: Throwable): CameraErrorCategory {
        val causeChain = generateSequence(t) { it.cause }.toList()
        causeChain.firstOrNull { it is CameraAccessException }?.let { cae ->
            return mapCameraAccessException(cae as CameraAccessException)
        }
        if (causeChain.any { it is SecurityException }) {
            return CameraErrorCategory.NOT_ALLOWED_PERMISSION
        }
        if (causeChain.any { it is IllegalArgumentException }) {
            return CameraErrorCategory.OVERCONSTRAINED
        }
        val msg = causeChain.joinToString(" ") { it.message.orEmpty() }.lowercase()
        return when {
            "in use" in msg || "busy" in msg || "max_cameras" in msg || "notreadable" in msg ->
                CameraErrorCategory.NOT_READABLE_BUSY
            "permission" in msg || "notallowed" in msg || "privacy" in msg || "camera_disabled" in msg ->
                CameraErrorCategory.NOT_ALLOWED_PERMISSION
            "overconstrained" in msg || "unsupported" in msg || "no valid" in msg ->
                CameraErrorCategory.OVERCONSTRAINED
            "not found" in msg || "no camera" in msg || "unavailable" in msg ->
                CameraErrorCategory.NOT_FOUND
            else -> CameraErrorCategory.INITIALIZATION_FAILED
        }
    }

    private fun mapCameraAccessException(e: CameraAccessException): CameraErrorCategory =
        when (e.reason) {
            CameraAccessException.CAMERA_IN_USE,
            CameraAccessException.MAX_CAMERAS_IN_USE -> CameraErrorCategory.NOT_READABLE_BUSY
            CameraAccessException.CAMERA_DISABLED -> CameraErrorCategory.NOT_ALLOWED_PERMISSION
            CameraAccessException.CAMERA_DISCONNECTED,
            CameraAccessException.CAMERA_ERROR -> CameraErrorCategory.INITIALIZATION_FAILED
            else -> CameraErrorCategory.INITIALIZATION_FAILED
        }

    fun buildErrorMetadata(category: CameraErrorCategory): Triple<String, String, String> {
        return when (category) {
            CameraErrorCategory.NONE -> Triple("", "", "")
            CameraErrorCategory.NOT_READABLE_BUSY -> Triple(
                "NotReadableError / CAMERA_IN_USE",
                "অন্য কোনো অ্যাপ (যেমন ভিডিও কল, স্ক্রিন রেকর্ডার বা ফ্ল্যাশলাইট অ্যাপ) বর্তমানে ক্যামেরা ব্যবহার করছে, অথবা সিস্টেম ক্যামেরা ব্যস্ত আছে। প্রথমে সব রিসোর্স রিলিজ করে পুনরায় চেষ্টা করুন। (নোট: Android-এ অ্যাপ থেকে সিস্টেম ক্যামেরা সার্ভিস রিস্টার্ট করা যায় না; শুধু এই অ্যাপের ক্যামেরা সেশন রিসেট করা যায়।)",
                "Another app (video call, recorder, or flashlight) is currently holding the camera, or the camera sensor is busy. Release resources and restart this app's camera session. (Note: Android apps cannot restart the privileged OS camera daemon directly.)"
            )
            CameraErrorCategory.NOT_ALLOWED_PERMISSION -> Triple(
                "NotAllowedError / CAMERA_DISABLED",
                "ক্যামেরা ব্যবহারের অনুমতি (Permission) দেওয়া নেই অথবা Android প্রাইভেসি ড্যাশবোর্ড থেকে 'Camera Access' বন্ধ করা আছে। অনুগ্রহ করে অ্যাপ অনুমতি এবং প্রাইভেসি সেটিংস চেক করুন।",
                "Camera permission is denied or blocked by Android's global Camera Privacy toggle. Please grant Camera permission or enable Camera Access in Android Privacy Settings."
            )
            CameraErrorCategory.OVERCONSTRAINED -> Triple(
                "OverconstrainedError",
                "অনুরোধ করা ক্যামেরা রেজোলিউশন বা কনফিগারেশন এই সেন্সরটি সমর্থন করছে না। অন্য ক্যামেরা ডিভাইস নির্বাচন করে বা ডিফল্ট প্রিভিউ দিয়ে পুনরায় টেস্ট করুন।",
                "The requested camera configuration or stream constraints are not supported by this lens. Switch lenses or retry with default preview settings."
            )
            CameraErrorCategory.NOT_FOUND -> Triple(
                "NotFoundError / NO_CAMERA",
                "ডিভাইসে সক্রিয় ফ্রন্ট বা রিয়ার ক্যামেরা সেন্সর পাওয়া যায়নি। হার্ডওয়্যার সংযোগ বা সেফ মোড সমস্যা থাকতে পারে।",
                "No compatible front or rear camera hardware was detected on this device."
            )
            CameraErrorCategory.INITIALIZATION_FAILED -> Triple(
                "InitializationFailure",
                "ক্যামেরা সেশন চালু করতে ব্যর্থ হয়েছে (${Build.MODEL})। আগের ক্যামেরা ট্র্যাক রিলিজ করে সেশন রিস্টার্ট করুন, অথবা ব্যাকগ্রাউন্ড ক্যামেরা অ্যাপ বন্ধ করুন।",
                "Camera session initialization failed on ${Build.MODEL}. Release camera resources and restart the session, or close background camera apps."
            )
        }
    }

    fun suggestedFixesFor(category: CameraErrorCategory): List<CameraFixAction> =
        when (category) {
            CameraErrorCategory.NOT_READABLE_BUSY -> listOf(
                CameraFixAction.RELEASE_RESOURCES,
                CameraFixAction.RESTART_SESSION,
                CameraFixAction.RETRY_REAR,
                CameraFixAction.RETRY_FRONT,
                CameraFixAction.OPEN_TROUBLESHOOTING
            )
            CameraErrorCategory.NOT_ALLOWED_PERMISSION -> listOf(
                CameraFixAction.CHECK_PERMISSIONS,
                CameraFixAction.CHECK_PRIVACY_ACCESS,
                CameraFixAction.RUN_TEST_AGAIN
            )
            CameraErrorCategory.OVERCONSTRAINED -> listOf(
                CameraFixAction.REFRESH_DEVICES,
                CameraFixAction.RETRY_REAR,
                CameraFixAction.RETRY_FRONT
            )
            CameraErrorCategory.NOT_FOUND -> listOf(
                CameraFixAction.REFRESH_DEVICES,
                CameraFixAction.CHECK_PRIVACY_ACCESS,
                CameraFixAction.OPEN_TROUBLESHOOTING
            )
            CameraErrorCategory.INITIALIZATION_FAILED -> listOf(
                CameraFixAction.RELEASE_RESOURCES,
                CameraFixAction.RESTART_SESSION,
                CameraFixAction.REFRESH_DEVICES,
                CameraFixAction.RUN_TEST_AGAIN
            )
            CameraErrorCategory.NONE -> listOf(
                CameraFixAction.RUN_TEST_AGAIN,
                CameraFixAction.RELEASE_RESOURCES
            )
        }
}
