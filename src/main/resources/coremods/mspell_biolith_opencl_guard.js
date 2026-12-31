/*
 * Narrow C2ME OpenCL compatibility override for the pinned C2ME/Biolith pair.
 * CoreMod is required because C2ME loads its configuration classes before Mixin
 * preparation. The guard bypass is opt-in and only skips incompatibleMod for:
 *   key = openclAccel.enableBiomesAcceleration, modId = biolith, predicate = *
 * All other C2ME compatibility checks remain untouched.
 */
function initializeCoreMod() {
    var Opcodes = Java.type("org.objectweb.asm.Opcodes");
    var InsnList = Java.type("org.objectweb.asm.tree.InsnList");
    var VarInsnNode = Java.type("org.objectweb.asm.tree.VarInsnNode");
    var FieldInsnNode = Java.type("org.objectweb.asm.tree.FieldInsnNode");
    var LdcInsnNode = Java.type("org.objectweb.asm.tree.LdcInsnNode");
    var MethodInsnNode = Java.type("org.objectweb.asm.tree.MethodInsnNode");
    var JumpInsnNode = Java.type("org.objectweb.asm.tree.JumpInsnNode");
    var LabelNode = Java.type("org.objectweb.asm.tree.LabelNode");
    var InsnNode = Java.type("org.objectweb.asm.tree.InsnNode");

    return {
        "mspellcompat_biolith_opencl_guard": {
            "target": {
                "type": "METHOD",
                "class": "com.ishland.c2me.base.common.config.ConfigSystem$ConfigAccessor",
                "methodName": "incompatibleMod",
                "methodDesc": "(Ljava/lang/String;Ljava/lang/String;)Lcom/ishland/c2me/base/common/config/ConfigSystem$ConfigAccessor;"
            },
            "transformer": function(method) {
                print("[MSpellCompat] CoreMod registered the opt-in Biolith guard transformer on ConfigAccessor.incompatibleMod");
                var continueOriginal = new LabelNode();
                var injected = new InsnList();

                // The native flag or the old Biolith GPU flag may request the batch path, but
                // the shared helper accepts it only for the exact tested mod versions.
                injected.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    "com/misp/mspellcompat/compat/c2me/BiolithC2MEBatchOptIn",
                    "isEnabledForPinnedPair",
                    "()Z",
                    false
                ));
                injected.add(new JumpInsnNode(Opcodes.IFEQ, continueOriginal));

                // this.key == the exact C2ME option being enabled?
                injected.add(new VarInsnNode(Opcodes.ALOAD, 0));
                injected.add(new FieldInsnNode(
                    Opcodes.GETFIELD,
                    "com/ishland/c2me/base/common/config/ConfigSystem$ConfigAccessor",
                    "key",
                    "Ljava/lang/String;"
                ));
                injected.add(new LdcInsnNode("openclAccel.enableBiomesAcceleration"));
                injected.add(new MethodInsnNode(
                    Opcodes.INVOKEVIRTUAL,
                    "java/lang/String",
                    "equals",
                    "(Ljava/lang/Object;)Z",
                    false
                ));
                injected.add(new JumpInsnNode(Opcodes.IFEQ, continueOriginal));

                // Only incompatibleMod("biolith", "*") is bypassed.
                injected.add(new LdcInsnNode("biolith"));
                injected.add(new VarInsnNode(Opcodes.ALOAD, 1));
                injected.add(new MethodInsnNode(
                    Opcodes.INVOKEVIRTUAL,
                    "java/lang/String",
                    "equals",
                    "(Ljava/lang/Object;)Z",
                    false
                ));
                injected.add(new JumpInsnNode(Opcodes.IFEQ, continueOriginal));

                injected.add(new LdcInsnNode("*"));
                injected.add(new VarInsnNode(Opcodes.ALOAD, 2));
                injected.add(new MethodInsnNode(
                    Opcodes.INVOKEVIRTUAL,
                    "java/lang/String",
                    "equals",
                    "(Ljava/lang/Object;)Z",
                    false
                ));
                injected.add(new JumpInsnNode(Opcodes.IFEQ, continueOriginal));

                // Runtime marker: emitted bytecode runs outside the CoreMod script sandbox.
                injected.add(new LdcInsnNode("MSpellCompat/C2ME-CoreMod"));
                injected.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    "java/lang/System",
                    "getLogger",
                    "(Ljava/lang/String;)Ljava/lang/System$Logger;",
                    false
                ));
                injected.add(new FieldInsnNode(
                    Opcodes.GETSTATIC,
                    "java/lang/System$Logger$Level",
                    "INFO",
                    "Ljava/lang/System$Logger$Level;"
                ));
                injected.add(new LdcInsnNode(
                    "[MSpellCompat] CoreMod intercepted C2ME's Biolith guard for openclAccel.enableBiomesAcceleration; per-source safety gate remains active"
                ));
                injected.add(new MethodInsnNode(
                    Opcodes.INVOKEINTERFACE,
                    "java/lang/System$Logger",
                    "log",
                    "(Ljava/lang/System$Logger$Level;Ljava/lang/String;)V",
                    true
                ));

                // Return this and skip only the known blanket Biolith guard.
                injected.add(new VarInsnNode(Opcodes.ALOAD, 0));
                injected.add(new InsnNode(Opcodes.ARETURN));
                injected.add(continueOriginal);
                method.instructions.insert(injected);
                return method;
            }
        }
    };
}
