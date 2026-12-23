package app.crimera.patches.newx.misc.crashlogs

import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.misc.extension.newXExtensionPatch
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXAction
import app.crimera.patches.settings.settingStrings
import app.crimera.patches.newx.utils.Constants.EXTENSION_PACKAGE
import app.crimera.patches.newx.utils.DetachedNewXMethodBatch
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val APPLICATION = "Landroid/app/Application;"
private const val CONTEXT = "Landroid/content/Context;"
private const val ATTACH = "attachBaseContext"
private const val X_APPLICATION = "Lcom/x/android/XApplication;"
private const val STARTUP_REPORT = "$EXTENSION_PACKAGE/misc/StartupCrashReport;"

@Suppress("unused")
val startupCrashReportPatch = patch(
    name = "Startup crash report",
    description = "When selected, keep the last uncaught Java error during early app initialization on this device. Manually save it within 24 hours of capture.",
    default = false,
) {
    unsupportedOnMount(default = false)
    compatibleWith(Compatibility(
        name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM,
        appIconColor = 0x000000, targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 29)),
    ))
    category("Experimental")
    dependsOn(newXExtensionPatch)

    newXAction(
        id = "newx.experimental.save_startup_crash_report",
        category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_save_startup_crash_report"),
        order = 75,
        handlerClassDescriptor = "$EXTENSION_PACKAGE/misc/StartupCrashReport\$SaveAction;",
    )

    execute {
        val attachMatch = requireExactlyOne("NewX application context attachment", Fingerprint(
            name = ATTACH,
            definingClass = X_APPLICATION,
            superclass = APPLICATION,
            parameters = listOf(CONTEXT),
            returnType = "V",
        ).scopedMatchAll())
        val createMatch = requireExactlyOne("NewX application initialization", Fingerprint(
            name = "onCreate", definingClass = X_APPLICATION, superclass = APPLICATION,
            parameters = emptyList(), returnType = "V",
        ).scopedMatchAll())
        val batch = DetachedNewXMethodBatch()
        val attach = batch.draft(attachMatch.classDef, attachMatch.method)
        val create = batch.draft(createMatch.classDef, createMatch.method)
        val returns = create.instructions.indices.filter { create.instructions[it].opcode == Opcode.RETURN_VOID }
        if (returns.isEmpty()) throw PatchException("NewX initialization has no normal completion")
        val superCall = requireExactlyOne("NewX framework context attachment", attach.instructions.withIndex().filter {
            val ref = it.value.getReference<MethodReference>()
            it.value.opcode in setOf(Opcode.INVOKE_SUPER, Opcode.INVOKE_SUPER_RANGE) &&
                ref?.definingClass == "Landroid/content/ContextWrapper;" && ref.name == ATTACH &&
                ref.parameterTypes.map(CharSequence::toString) == listOf(CONTEXT) && ref.returnType == "V"
        }).index
        attach.insertHook(superCall + 1, relocateBranchTargets = false) {
            invokeStatic(methodReference("$STARTUP_REPORT->install($CONTEXT)V"), attach.p0Register)
        }
        // Redirect normal branches targeting a return through completion too. Exceptional exits
        // remain unchanged and can still be recorded within the independent time bound.
        returns.asReversed().forEach { index ->
            create.insertHook(index, relocateBranchTargets = true) {
                invokeStatic(methodReference("$STARTUP_REPORT->completeStartup()V"))
            }
        }
        batch.commit()
    }
}
