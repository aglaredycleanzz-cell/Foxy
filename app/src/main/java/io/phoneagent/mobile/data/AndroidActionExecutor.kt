package io.phoneagent.mobile.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

sealed class DeviceActionResult {
    data class AwaitingUserVerification(val url: String) : DeviceActionResult()
    data class Rejected(val reason: String) : DeviceActionResult()
}

/**
 * First narrowly scoped Android action.
 *
 * It can only dispatch an HTTP(S) URL from a task that the user has already
 * approved. It never reports completion based on startActivity returning.
 */
class AndroidActionExecutor(
    private val context: Context,
    private val taskStore: TaskStore
) {
    fun openApprovedUrl(taskId: String): DeviceActionResult {
        val task = taskStore.loadTasks().firstOrNull { it.id == taskId }
            ?: return DeviceActionResult.Rejected("المهمة غير موجودة.")

        if (task.status != TaskStatus.APPROVED_WAITING_FOR_ENGINE) {
            return DeviceActionResult.Rejected("يجب اعتماد المهمة قبل تنفيذها.")
        }

        val url = TaskUrlParser.extractHttpUrl(task.title)
            ?: return DeviceActionResult.Rejected("لا يحتوي الطلب على رابط HTTP أو HTTPS صالح.")

        val started = taskStore.transitionTask(
            taskId = taskId,
            target = TaskStatus.RUNNING,
            message = "بدأ FOXY إرسال طلب فتح الرابط إلى Android."
        ) ?: return DeviceActionResult.Rejected("تعذر بدء المهمة؛ تحقق من حالتها الحالية.")

        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)

            val verifying = taskStore.transitionTask(
                taskId = started.id,
                target = TaskStatus.VERIFYING,
                message = "قبل Android طلب فتح الرابط. ننتظر تأكيد المستخدم أن الصفحة ظهرت."
            )
            if (verifying == null) {
                DeviceActionResult.Rejected("أُرسل طلب الفتح، لكن تعذر حفظ حالة التحقق.")
            } else {
                DeviceActionResult.AwaitingUserVerification(url)
            }
        } catch (_: ActivityNotFoundException) {
            taskStore.transitionTask(
                taskId = taskId,
                target = TaskStatus.FAILED,
                message = "لم يعثر Android على تطبيق قادر على فتح الرابط."
            )
            DeviceActionResult.Rejected("لا يوجد تطبيق متاح لفتح الرابط على هذا الجهاز.")
        } catch (_: SecurityException) {
            taskStore.transitionTask(
                taskId = taskId,
                target = TaskStatus.FAILED,
                message = "رفض Android تشغيل طلب فتح الرابط."
            )
            DeviceActionResult.Rejected("رفض Android تنفيذ طلب فتح الرابط.")
        } catch (_: IllegalArgumentException) {
            taskStore.transitionTask(
                taskId = taskId,
                target = TaskStatus.FAILED,
                message = "رفض Android عنوان الرابط المرسل."
            )
            DeviceActionResult.Rejected("عنوان الرابط غير صالح لفتحه.")
        }
    }

    fun confirmUrlOpened(taskId: String): Boolean =
        taskStore.transitionTask(
            taskId = taskId,
            target = TaskStatus.COMPLETED,
            message = "أكد المستخدم ظهور الصفحة بعد العودة إلى FOXY.",
            verificationEvidence = "تأكيد المستخدم لظهور الصفحة في المتصفح."
        ) != null
}
