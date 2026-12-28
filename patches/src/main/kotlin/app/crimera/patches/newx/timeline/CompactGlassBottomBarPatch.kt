package app.crimera.patches.newx.timeline

import app.morphe.patcher.patch.classDefForEach
import app.crimera.bytecode.RegisterLimit
import app.crimera.bytecode.Target
import app.crimera.bytecode.insertHook
import app.crimera.bytecode.methodReference
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.newXToggle
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.settingStrings
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.iface.ClassDef
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.string
import app.crimera.patches.settings.SettingsRegistrationState
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.value.FloatEncodedValue
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

private const val GLASS = "Lcom/x/ui/common/glass/"
private const val MOD = "Landroidx/compose/ui/Modifier;"
private const val COMPOSER = "Landroidx/compose/runtime/Composer;"
private const val FUNCTION = "Lkotlin/jvm/functions/Function1;"
private const val BRIDGE = "Lapp/morphe/extension/newx/timeline/CompactGlassPaint;"

@Suppress("unused")
val compactGlassBottomBarPatch = patch(
    name = "Compact glass navigation bar",
    description = "Make the glass pill shorter.",
    default = true,
) {
    unsupportedOnMount(default = true)
    compatibleWith(Compatibility(
        name = "NewX", packageName = "com.twitter.android", apkFileType = ApkFileType.APKM,
        appIconColor = 0x000000, targets = listOf(AppTarget(version = "12.53.0-prod.01", minSdk = 29), AppTarget(version = "12.54.3-prod.01", minSdk = 29)),
    ))
    category("Experimental")
    dependsOn(glassIndicatorPaintPatch)
    newXToggle(
        id = "newx.experimental.compact_navigation_bar", category = Categories.EXPERIMENTAL,
        strings = settingStrings("piko_newx_compact_navigation_bar"),
        order = 67, defaultValue = false, rebootApp = true,
    )
    execute {
        val HOST = requireExactlyOne("NewX glass bottom-bar renderer", Fingerprint(
            definingClass = GLASS, filters = listOf(string("GlassBottomBarPress")),
        ).scopedMatchAll()).originalMethod.definingClass
        val shell = requireExactlyOne("NewX native glass pill paint", Fingerprint(
            definingClass = HOST, returnType = "V",
            custom = { method, _ ->
                method.implementation?.instructions?.any { it.getReference<MethodReference>().isGlassSurface() } == true
            },
        ).scopedMatchAll())
        for ((name, stock) in listOf("a" to 56f, "b" to 62f, "c" to 4f)) {
            requireExactlyOne("NewX stock glass dimension $name", shell.classDef.staticFields.filter {
                it.name == name && it.type == "F" && (it.initialValue as? FloatEncodedValue)?.value == stock
            })
        }
        val method = shell.method
        val callSite = requireExactlyOne("NewX native glass background", method.instructions.indices.filter { i ->
            method.instructions[i].getReference<MethodReference>().isGlassSurface()
        })
        val materialize = method.instructions.mapNotNull { it.getReference<MethodReference>() }.first {
            it.definingClass == "Landroidx/compose/ui/a;" &&
                it.parameterTypes.map(CharSequence::toString) == listOf(COMPOSER, MOD) && it.returnType == MOD
        }.toString()
        fun hostCall(index: Int, types: (List<String>) -> Boolean): Boolean {
            val ref = method.instructions[index].getReference<MethodReference>() ?: return false
            return ref.definingClass == HOST && types(ref.parameterTypes.map(CharSequence::toString))
        }
        val controls = requireExactlyOne("NewX native glass button row", (callSite + 1 until method.instructions.size).filter { i ->
            method.instructions[i] is Instruction3rc && hostCall(i) { it.size >= 15 && it[0] == TRANSITION }
        })
        val rowReference = method.instructions[controls].getReference<MethodReference>()!!
        val height = requireExactlyOne("NewX outer glass shell height", (0 until callSite).filter { i ->
            val ref = method.instructions[i].getReference<MethodReference>()
            ref?.definingClass?.startsWith("Landroidx/compose/foundation/layout/") == true && ref.returnType == MOD &&
                ref.parameterTypes.map(CharSequence::toString) == listOf("F", "F", "I", MOD)
        })
        val result = method.instructions[height + 1] as? OneRegisterInstruction
            ?: throw PatchException("NewX outer glass shell modifier missing")
        val dst = result.registerA
        val outer = requireExactlyOne("NewX outer glass shell materializer", (height + 2..height + 18).filter { i ->
            val call = method.instructions.getOrNull(i) as? Instruction35c ?: return@filter false
            call.getReference<MethodReference>()?.toString() == materialize && call.registerD == dst
        })
        val composer = (method.instructions[outer] as Instruction35c).registerC
        val nativeOverlay = requireExactlyOne("NewX native glass shell sibling", (outer + 1 until callSite).filter { i ->
            hostCall(i) { it.size == 4 && it[0].startsWith(GLASS) && it[1] == MOD && it[2] == COMPOSER }
        })
        if (result.opcode != Opcode.MOVE_RESULT_OBJECT || dst != 0 || composer != 9 ||
            !(height < outer && outer < nativeOverlay && nativeOverlay < callSite && callSite < controls)) {
            throw PatchException("NewX outer glass shell boundary shifted")
        }
        val drawFunctions = Fingerprint(
            definingClass = "Landroidx/compose/ui/draw/", returnType = MOD, parameters = listOf(MOD, FUNCTION),
            custom = { m, _ -> AccessFlags.STATIC.isSet(m.accessFlags) },
        ).scopedMatchAll()
        // Of the three draw modifiers only drawWithContent has a one-node element whose node never
        // draws the content itself (drawBehind does; drawWithCache allocates two objects).
        val drawWithContent = requireExactlyOne("Compose drawWithContent", drawFunctions.mapNotNull { match ->
            fun allocations(type: String, methodFilter: (String) -> Boolean) = classDefBy(type).methods
                .filter { methodFilter(it.name) }
                .flatMap { it.implementation?.instructions?.toList().orEmpty() }
                .filter { it.opcode == Opcode.NEW_INSTANCE }
                .mapNotNull { it.getReference<TypeReference>()?.type }
                .filter { it.startsWith("Landroidx/compose/ui/draw/") }.distinct()
            val element = match.originalMethod.implementation!!.instructions
                .first { it.opcode == Opcode.NEW_INSTANCE }.getReference<TypeReference>()!!.type
            val node = allocations(element) { it != "<init>" && it != "<clinit>" }.singleOrNull() ?: return@mapNotNull null
            val draw = classDefBy(node).methods.singleOrNull { m ->
                m.returnType == "V" && m.parameterTypes.size == 1 &&
                    m.parameterTypes.first().toString().startsWith("Landroidx/compose/ui/node/")
            } ?: return@mapNotNull null
            val drawsContent = draw.implementation!!.instructions.any {
                val ref = it.getReference<MethodReference>()
                ref?.definingClass?.startsWith("Landroidx/compose/ui/node/") == true && ref.returnType == "V" &&
                    ref.parameterTypes.isEmpty()
            }
            if (drawsContent) null else match.originalMethod to draw.parameterTypes.first().toString()
        })
        val (drawWithContentMethod, drawScope) = drawWithContent
        val drawWithContentRef = "${drawWithContentMethod.definingClass}->${drawWithContentMethod.name}($MOD$FUNCTION)$MOD"
        val clip = requireExactlyOne("Compose clip", Fingerprint(
            definingClass = "Landroidx/compose/ui/draw/", returnType = MOD,
            custom = { m, _ ->
                val types = m.parameterTypes.map(CharSequence::toString)
                AccessFlags.STATIC.isSet(m.accessFlags) && types.size == 2 && types[0] == MOD &&
                    types[1].startsWith("Landroidx/compose/ui/graphics/")
            },
        ).scopedMatchAll()).originalMethod
        val graphicsLayer = requireExactlyOne("Compose graphicsLayer", Fingerprint(
            definingClass = "Landroidx/compose/ui/graphics/", returnType = MOD, parameters = listOf(MOD, FUNCTION),
            custom = { m, _ -> AccessFlags.STATIC.isSet(m.accessFlags) },
        ).scopedMatchAll()).originalMethod
        val graphicsLayerRef = "${graphicsLayer.definingClass}->${graphicsLayer.name}($MOD$FUNCTION)$MOD"
        val clipRef = "${clip.definingClass}->${clip.name}($MOD${clip.parameterTypes[1]})$MOD"
        installSplitBackdrop(HOST, shell.classDef, method, callSite, controls, composer, drawWithContentRef, clipRef)
        method.insertHook(outer, excludedRegisters = listOf(dst, composer), relocateBranchTargets = false) {
            val layer = scratchRegister(RegisterLimit.FOUR_BIT)
            val paint = scratchRegister(RegisterLimit.FOUR_BIT)
            invokeStatic(methodReference("$BRIDGE->centeredLayer(Ljava/lang/Object;)$FUNCTION"), composer)
            moveResult(layer, FUNCTION)
            ifEqz(layer, Target.Original)
            invokeStatic(methodReference("$BRIDGE->smallerPaint(Ljava/lang/Object;)$FUNCTION"), composer)
            moveResult(paint, FUNCTION)
            ifEqz(paint, Target.Original)
            // The old 0.88 interactive transform stays; X's painted width stays at 0.82.
            // Anchor vertical paint to the original bottom without moving the touch nodes.
            invokeStatic(methodReference(graphicsLayerRef), dst, layer)
            moveResult(dst, MOD)
            invokeStatic(methodReference(drawWithContentRef), dst, paint)
            moveResult(dst, MOD)
        }
        val row = requireExactlyOne("NewX native glass glyph container", Fingerprint(
            definingClass = HOST, name = rowReference.name, returnType = "V",
        ).scopedMatchAll().filter {
            it.originalMethod.parameterTypes.map(CharSequence::toString) ==
                rowReference.parameterTypes.map(CharSequence::toString)
        }).method
        val paintBoundary = requireExactlyOne("NewX glass glyph-only modifier boundary", row.instructions.indices.filter { i ->
            val ref = row.instructions[i].getReference<MethodReference>() ?: return@filter false
            ref.definingClass == HOST && ref.returnType == MOD && ref.parameterTypes.map(CharSequence::toString).sorted() ==
                listOf(MOD, "Z", FN0).sorted()
        })
        val iconModifier = row.instructions.getOrNull(paintBoundary + 1) as? OneRegisterInstruction
        val iconContent = requireExactlyOne("NewX native per-item glyph content", (paintBoundary + 2..paintBoundary + 75).filter { i ->
            row.instructions.getOrNull(i)?.getReference<MethodReference>()?.toString() ==
                "Landroidx/compose/runtime/internal/g;->invoke(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"
        })
        // The per-item key is the content lambda's first argument, loaded just before the call.
        val itemArgument = (row.instructions[iconContent] as Instruction35c).registerD
        val item = (iconContent - 1 downTo iconContent - 3).mapNotNull { row.instructions[it] as? TwoRegisterInstruction }
            .firstOrNull { it.opcode == Opcode.MOVE_OBJECT_FROM16 && it.registerA == itemArgument }
            ?: throw PatchException("Native glass glyph item register moved")
        val itemSource = item.registerB
        if (iconModifier?.opcode != Opcode.MOVE_RESULT_OBJECT || iconModifier.registerA != 0 ||
            (paintBoundary + 2 until iconContent).any {
                val written = row.instructions[it]
                written.opcode.setsRegister() && (written as? OneRegisterInstruction)?.registerA == itemSource
            }) {
            throw PatchException("Native glass glyph-only registers moved")
        }
        row.insertHook(paintBoundary + 2, excludedRegisters = listOf(0, itemSource), relocateBranchTargets = false) {
            val paint = scratchRegister(RegisterLimit.FOUR_BIT)
            move(paint, itemSource, "Ljava/lang/Object;")
            invokeStatic(methodReference("$BRIDGE->glyphPaint(Ljava/lang/Object;)$FUNCTION"), paint)
            moveResult(paint, FUNCTION)
            ifEqz(paint, Target.Original)
            // Ordinary icons need inverse Y scaling. Compose has its own two-color art.
            invokeStatic(methodReference(drawWithContentRef), 0, paint)
            moveResult(0, MOD)
        }
        registerGlassDrawScopes(drawScope) { classDefBy(it) }
    }
}

private fun MethodReference?.isGlassSurface(): Boolean {
    if (this == null || !definingClass.startsWith(GLASS) || returnType != MOD) return false
    val types = parameterTypes.map(CharSequence::toString)
    return types.size == 12 && types[0] == MOD && types[1] == FUNCTION && types[9] == COMPOSER
}

private const val DRAW_SCOPE_CLASS = "Landroidx/compose/ui/graphics/drawscope/d;"

/**
 * The draw scope's size getter among [calls]. The scope also has a center getter with the same
 * shape, which derives its value from the size, so require a plain read of the draw context.
 */
internal fun drawScopeSizeGetter(calls: List<MethodReference>, scope: ClassDef): String {
    val name = requireExactlyOne("Compose draw scope size getter", calls
        .filter { it.definingClass == DRAW_SCOPE_CLASS && it.parameterTypes.isEmpty() && it.returnType == "J" }
        .map { it.name }.distinct())
    val getter = requireExactlyOne("Compose draw scope size declaration", scope.methods.filter {
        it.name == name && it.returnType == "J" && it.parameterTypes.isEmpty()
    })
    if (getter.implementation?.instructions?.none { it.opcode == Opcode.INVOKE_STATIC } != true) {
        throw PatchException("Compose draw scope size getter derives its value: $name")
    }
    return name
}

/** Hands the in-app draw bridge the Compose names it reflects on. */
private fun registerGlassDrawScopes(drawScope: String, classDefBy: (String) -> ClassDef) {
    val indicator = requireExactlyOne("NewX native glass indicator draw", glassIndicatorDraw().scopedMatchAll())
    val scopeCalls = indicator.originalMethod.implementation!!.instructions
        .mapNotNull { it.getReference<MethodReference>() }
        .filter { it.definingClass == DRAW_SCOPE_CLASS && it.parameterTypes.isEmpty() }
    val size = drawScopeSizeGetter(scopeCalls, classDefBy(DRAW_SCOPE_CLASS))
    val context = requireExactlyOne("Compose draw context getter", scopeCalls
        .filter { !it.returnType.startsWith("Landroidx/") && it.returnType.startsWith("L") }
        .distinctBy { it.name + it.returnType })
    val canvasType = requireExactlyOne("Compose Android canvas", Fingerprint(
        definingClass = "Landroidx/compose/ui/graphics/", returnType = "V", parameters = emptyList(),
        custom = { m, classDef ->
            classDef.interfaces.size == 1 && m.implementation?.instructions?.any {
                it.getReference<MethodReference>()?.toString() == "Landroid/graphics/Canvas;->restore()V"
            } == true
        },
    ).scopedMatchAll().map { it.classDef.interfaces.single() }.distinct())
    val canvas = requireExactlyOne("Compose draw context canvas", classDefBy(context.returnType).methods.filter {
        it.parameterTypes.isEmpty() && it.returnType == canvasType
    }).name
    val layer = requireExactlyOne("Compose graphics layer scope", Fingerprint(
        definingClass = "Landroidx/compose/ui/graphics/", name = "p", returnType = "V", parameters = listOf("F"),
        custom = { method, classDef ->
            // The scope stores the value itself; GraphicsLayer forwards it to its platform impl.
            method.implementation?.instructions?.any { it.opcode == Opcode.IPUT } == true &&
            classDef.methods.any { it.name == "q" && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf("F") } &&
                !AccessFlags.ABSTRACT.isSet(classDef.accessFlags)
        },
    ).scopedMatchAll()).originalMethod.definingClass

    // The in-app draw code saves, moves and restores X's canvas. Each call is named by the
    // Android canvas method its implementation forwards to.
    val canvasClass = requireExactlyOne("Compose Android canvas implementation", Fingerprint(
        definingClass = "Landroidx/compose/ui/graphics/", returnType = "V", parameters = emptyList(),
        custom = { m, classDef ->
            classDef.interfaces.singleOrNull() == canvasType && m.implementation?.instructions?.any {
                it.getReference<MethodReference>()?.toString() == "Landroid/graphics/Canvas;->restore()V"
            } == true
        },
    ).scopedMatchAll().map { it.classDef }.distinct())
    fun canvasCall(android: String) = requireExactlyOne("Compose canvas $android", canvasClass.methods.filter { method ->
        val parameters = android.substringAfter('(').substringBefore(')')
        method.parameterTypes.joinToString("") == parameters && method.implementation?.instructions?.any {
            it.getReference<MethodReference>()?.toString() == "Landroid/graphics/Canvas;->$android"
        } == true
    }).name
    val drawContent = resolveDrawContent()
    val canvasCalls = listOf(canvasCall("save()I"), canvasCall("restore()V"), canvasCall("translate(FF)V"),
        canvasCall("scale(FF)V"), drawContent, resolveSnapshotState().valueField).joinToString("|")
    requireHostMembers(layer, "p(F):V", "q(F):V")

    SettingsRegistrationState.inject {
        val first = scratchRegister(RegisterLimit.FOUR_BIT)
        val second = scratchRegister(RegisterLimit.FOUR_BIT)
        val third = scratchRegister(RegisterLimit.FOUR_BIT)
        constClass(first, layer); constClass(second, drawScope)
        invokeStatic(methodReference("$BRIDGE->registerScopes(Ljava/lang/Class;Ljava/lang/Class;)V"), first, second)
        constString(first, size); constString(second, context.name); constString(third, canvas)
        invokeStatic(methodReference("$BRIDGE->registerNames(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"),
            first, second, third)
        constString(first, canvasCalls)
        invokeStatic(methodReference("$BRIDGE->registerCanvas(Ljava/lang/String;)V"), first)
    }
}

private const val OBJ = "Ljava/lang/Object;"
private const val TRANSITION = "Landroidx/compose/animation/core/p;"
private const val FN0 = "Lkotlin/jvm/functions/Function0;"
private const val FN2 = "Lkotlin/jvm/functions/Function2;"

private fun installSplitBackdrop(
    HOST: String, host: MutableClass, shell: MutableMethod, nativePaint: Int, row: Int, composer: Int,
    drawWithContent: String, setup: String,
) {
    val body = shell.instructions
    // The stock renderer inlines a Box; its own references are the current names of every
    // Compose API the split wrapper needs.
    val calls = body.mapNotNull { it.getReference<MethodReference>() }
    val R0 = "Landroidx/compose/runtime/r0;"
    fun fieldAt(index: Int) = body[index].getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()!!
    val measureAt = body.indices.first { i ->
        body[i].getReference<MethodReference>()?.let { it.definingClass == "Landroidx/compose/foundation/layout/u;" &&
            it.parameterTypes.lastOrNull()?.toString() == "Z" && it.parameterTypes.size == 2 } == true
    }
    val measure = body[measureAt].getReference<MethodReference>()!!.toString()
    val alignment = fieldAt((measureAt downTo 0).first { body[it].opcode == Opcode.SGET_OBJECT })
    val hashField = body.first { it.opcode == Opcode.IGET_WIDE && it.getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()?.definingClass == R0 }
        .getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()!!.toString()
    val insertingField = body.first { it.opcode == Opcode.IGET_BOOLEAN && it.getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()?.definingClass == R0 }
        .getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()!!.toString()
    val locals = calls.first { it.definingClass == R0 && it.parameterTypes.isEmpty() &&
        it.returnType.startsWith("Landroidx/compose/runtime/internal/") }.toString()
    val createAt = body.indices.first { i ->
        body[i].getReference<MethodReference>()?.let { it.definingClass == R0 &&
            it.parameterTypes.map(CharSequence::toString) == listOf(FN0) && it.returnType == "V" } == true
    }
    val create = body[createAt].getReference<MethodReference>()!!.toString()
    val factory = fieldAt((createAt downTo 0).first { body[it].opcode == Opcode.SGET_OBJECT })
    fun isRunnerCall(i: Int) = body[i].getReference<MethodReference>()?.let {
        it.definingClass == R0 && it.parameterTypes.isEmpty() && it.returnType == "V"
    } == true
    val startNode = body[(createAt downTo 0).first { isRunnerCall(it) }].getReference<MethodReference>()!!.toString()
    val reuseNode = body[(createAt until body.size).first { isRunnerCall(it) }].getReference<MethodReference>()!!.toString()
    fun isSetter(i: Int) = body[i].getReference<MethodReference>()?.let {
        it.definingClass.startsWith("Landroidx/compose/runtime/") && it.returnType == "V" &&
            it.parameterTypes.map(CharSequence::toString) == listOf(COMPOSER, OBJ, FN2)
    } == true
    val setterAt = (createAt until body.size).filter { isSetter(it) }.take(4)
    val setter = body[setterAt.first()].getReference<MethodReference>()!!.toString()
    val slots = (createAt until setterAt.last()).filter { i ->
        body[i].opcode == Opcode.SGET_OBJECT && fieldAt(i).definingClass.startsWith("Landroidx/compose/ui/node/")
    }.map { fieldAt(it) }
    val applied = (setterAt[2] until setterAt[3]).mapNotNull { body[it].getReference<MethodReference>() }.single {
        it.parameterTypes.map(CharSequence::toString) == listOf(COMPOSER) && it.returnType == "V"
    }.toString()
    if (slots.size != 4) throw PatchException("NewX glass shell node slots moved: ${slots.size}")
    val scopeAt = body.indices.first { i ->
        body[i].getReference<MethodReference>()?.definingClass == "Landroidx/compose/foundation/layout/z;"
    }
    val matchParent = body[scopeAt].getReference<MethodReference>()!!.toString()
    val boxScope = fieldAt((scopeAt downTo 0).first { body[it].opcode == Opcode.SGET_OBJECT &&
        fieldAt(it).definingClass == "Landroidx/compose/foundation/layout/z;" })
    val emptyModifier = fieldAt((scopeAt downTo 0).first { body[it].opcode == Opcode.SGET_OBJECT &&
        fieldAt(it).definingClass != "Landroidx/compose/foundation/layout/z;" })
    val materialize = calls.first { it.definingClass == "Landroidx/compose/ui/a;" &&
        it.parameterTypes.map(CharSequence::toString) == listOf(COMPOSER, MOD) && it.returnType == MOD }.toString()
    val call = body[nativePaint] as? Instruction3rc
        ?: throw PatchException("NewX glass backdrop is not a range call")
    val native = call.getReference<MethodReference>() ?: throw PatchException("NewX glass backdrop reference missing")
    val params = native.parameterTypes.map(CharSequence::toString)
    val nullSlot = requireExactlyOne("NewX absent optional backdrop draw", (nativePaint - 12 until nativePaint).filter { i ->
        val inst = body[i]
        inst.opcode == Opcode.CONST_16 && (inst as? OneRegisterInstruction)?.registerA == 17 &&
            (inst as? NarrowLiteralInstruction)?.narrowLiteral == 0
    })
    val indicator = requireExactlyOne("NewX separate glass indicator", (nativePaint + 1 until row).filter { i ->
        body[i].getReference<MethodReference>()?.let {
            it.definingClass == HOST && it.parameterTypes.take(2).map(CharSequence::toString) == listOf("J", TRANSITION)
        } == true
    })
    val closeRef = "$R0->u(Z)V"
    fun closesNodeAt(index: Int): Boolean = body.getOrNull(index)?.let {
        it.getReference<MethodReference>()?.toString() == closeRef &&
            it.registersUsed == listOf(composer, 1)
    } == true
    // The close immediately after the indicator ends the accessory Box. The row is
    // still a child of the Column. Close our wrapper only after that Column ends.
    val restoreComposer = body.getOrNull(row + 1) as? TwoRegisterInstruction
    val columnClose = row + 2
    val impl = shell.implementation ?: throw PatchException("NewX glass shell missing implementation")
    val frameFlag = 28
    val frameStart = impl.registerCount - shell.parameterTypes.size
    val transition = frameStart + 1
    val selected = frameStart + 13
    val result = body[nativePaint + 1] as? OneRegisterInstruction
    if (call.opcode != Opcode.INVOKE_STATIC_RANGE || call.startRegister != 16 || call.registerCount != 12 ||
        params.size != 12 || params[0] != MOD || params[1] != FUNCTION || params[9] != COMPOSER ||
        result?.opcode != Opcode.MOVE_RESULT_OBJECT || result.registerA != 3 ||
        shell.parameterTypes.getOrNull(1)?.toString() != TRANSITION ||
        shell.parameterTypes.getOrNull(13)?.toString()?.startsWith("Lcom/x/navigation/") != true ||
        (nullSlot + 1 until nativePaint).any { 17 in body[it].registersUsed } ||
        (indicator + 1..indicator + 3).none { closesNodeAt(it) &&
            (indicator + 1 until it).all { between -> body[between].opcode.name.startsWith("move") } } ||
        restoreComposer?.opcode != Opcode.MOVE_OBJECT_FROM16 ||
        restoreComposer.registerA != composer || restoreComposer.registerB != 16 ||
        !closesNodeAt(columnClose) || !closesNodeAt(columnClose + 1) ||
        body.getOrNull(columnClose + 2)?.opcode != Opcode.GOTO ||
        (nativePaint until body.size).any { frameFlag in body[it].registersUsed } ||
        (nativePaint + 1..nativePaint + 5).none { body[it].opcode == Opcode.SGET_OBJECT &&
            (body[it] as? OneRegisterInstruction)?.registerA == 4 }
    ) throw PatchException("NewX independent glass backdrop boundaries moved")

    val helpers = mutableListOf<MutableMethod>()
    fun helper(name: String, types: List<String>, returnType: String, locals: Int, smali: String): String {
        val definition = MutableMethod(ImmutableMethod(HOST, name,
            types.map { ImmutableMethodParameter(it, emptySet(), null) }, returnType,
            AccessFlags.PRIVATE.value or AccessFlags.STATIC.value or AccessFlags.SYNTHETIC.value,
            emptySet(), emptySet(), MutableMethodImplementation(types.size + locals)))
        definition.addInstructions(0, smali.trimIndent())
        helpers.add(definition)
        return "$HOST->$name(${types.joinToString("")})$returnType"
    }
    val box = helper("pikoGlassBackdropBox", listOf(MOD, R0, "Z"), "V", 5, """
        sget-object v0, ${alignment.definingClass}->a:${alignment.type}
        invoke-static {v0, p2}, $measure
        move-result-object v0
        iget-wide v1, p1, $hashField
        invoke-static {v1, v2}, Ljava/lang/Long;->hashCode(J)I
        move-result v1
        invoke-virtual {p1}, $locals
        move-result-object v2
        invoke-static {p1, p0}, $materialize
        move-result-object v3
        invoke-virtual {p1}, $startNode
        iget-boolean v4, p1, $insertingField
        if-eqz v4, :reuse
        sget-object v4, $factory
        invoke-virtual {p1, v4}, $create
        goto :update
        :reuse
        invoke-virtual {p1}, $reuseNode
        :update
        sget-object v4, ${slots[0]}
        invoke-static {p1, v0, v4}, $setter
        sget-object v4, ${slots[1]}
        invoke-static {p1, v2, v4}, $setter
        invoke-static {v1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
        move-result-object v1
        sget-object v4, ${slots[2]}
        invoke-static {p1, v1, v4}, $setter
        invoke-static {p1}, $applied
        sget-object v4, ${slots[3]}
        invoke-static {p1, v3, v4}, $setter
        return-void
    """)
    val open = helper("pikoGlassBackdropOpen", params, MOD, 4, """
        move-object/from16 v0, p9
        check-cast v0, $R0
        if-eqz p1, :combined
        const v1, 0x39109cb2
        invoke-virtual {v0, v1}, $R0->n0(I)V
        # The unscaled wrapper takes the Column's exact size and carries the existing cutout once.
        const/4 v1, 1
        invoke-static {p0, v0, v1}, $box
        sget-object v1, $boxScope
        sget-object v2, $emptyModifier
        invoke-virtual {v1, v2}, $matchParent
        move-result-object v1
        # Before the renderer's own native shadow/clip, so the backdrop clip scales with it.
        invoke-static {v1, p1}, $drawWithContent
        move-result-object p0
        const/4 p1, 0
        invoke-static/range {p0 .. p11}, $native
        move-result-object v1
        const/4 v2, 0
        invoke-static {v1, v0, v2}, $box
        const/4 v2, 1
        invoke-virtual {v0, v2}, $closeRef
        # The original Column keeps its baseline rounded clip and both stock children.
        sget-object v1, $emptyModifier
        invoke-static {v1, p6}, $setup
        move-result-object v1
        return-object v1
        :combined
        const v1, 0x39109cb3
        invoke-virtual {v0, v1}, $R0->n0(I)V
        invoke-static/range {p0 .. p11}, $native
        move-result-object v1
        return-object v1
    """)
    val end = helper("pikoGlassBackdropClose", listOf(R0, FUNCTION), "V", 1, """
        if-eqz p1, :group
        const/4 v0, 1
        invoke-virtual {p0, v0}, $closeRef
        :group
        const/4 v0, 0
        invoke-virtual {p0, v0}, $closeRef
        return-void
    """)
    // Detached edits can resolve the writer-facing view before helpers are added.
    // Make all three definitions visible to both lookups and the DEX writer.
    val indexed = host.methods
    val direct = host.directMethods
    if (host.type != HOST || helpers.distinct().size != 3 ||
        helpers.any { it in indexed || it in direct || it in host.virtualMethods }
    ) throw PatchException("NewX glass backdrop helpers already exist or moved")
    helpers.forEach { helper ->
        if (!indexed.add(helper) || !direct.add(helper) ||
            indexed.count { it === helper } != 1 || direct.count { it === helper } != 1
        ) throw PatchException("NewX glass backdrop helper is not registered for DEX emission")
    }
    shell.addInstructions(columnClose + 1, """
        move-object/from16 v2, v$frameFlag
        invoke-static {v$composer, v2}, $end
    """.trimIndent())
    impl.replaceInstruction(nativePaint, BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, call.startRegister,
        call.registerCount, ImmutableMethodReference(HOST, "pikoGlassBackdropOpen", params, MOD)))
    check(open == "$HOST->pikoGlassBackdropOpen(${params.joinToString("")})$MOD")
    shell.addInstructions(nativePaint, """
        move-object/from16 v3, v$transition
        move-object/from16 v4, v$selected
        invoke-static {v$composer, v3, v4}, $BRIDGE->splitBackdropPaint($OBJ$OBJ$OBJ)$FUNCTION
        move-result-object v$frameFlag
        move-object/from16 v17, v$frameFlag
    """.trimIndent())
}
