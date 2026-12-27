package io.github.brainage04.minecraftmodconventions.gradle.production;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.security.ProtectionDomain;

/**
 * Runs inside the GameTest run's JVM, from a JAR that holds only this class and {@link MessageCollector}, so it uses nothing but the JDK.
 *
 * <p>{@code MinecraftServer.forceSynchronousWrites} returns true (MinecraftServer.java:1956 in 26.3) and
 * {@code GameTestServer} keeps that, so the server opens its region files with DSYNC (RegionFile.java:67) and waits for
 * the disk on every write when it saves the world that the next run deletes.
 */
public final class TestServerAgent implements ClassFileTransformer {
    static final String TARGET = "net/minecraft/gametest/framework/GameTestServer";
    static final String METHOD = "forceSynchronousWrites";

    private TestServerAgent() {
    }

    public static void premain(String arguments, Instrumentation instrumentation) {
        instrumentation.addTransformer(new TestServerAgent());
        instrumentation.addTransformer(MessageCollector.install(Path.of(arguments)));
    }

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
        return TARGET.equals(name) ? withoutSynchronousWrites(bytes) : null;
    }

    static byte[] withoutSynchronousWrites(byte[] gameTestServer) {
        ClassFile classFile = ClassFile.of();
        return classFile.transformClass(classFile.parse(gameTestServer), ClassTransform.endHandler(type ->
                type.withMethodBody(METHOD, MethodTypeDesc.of(ConstantDescs.CD_boolean), ClassFile.ACC_PUBLIC,
                        code -> code.iconst_0().ireturn())));
    }
}
