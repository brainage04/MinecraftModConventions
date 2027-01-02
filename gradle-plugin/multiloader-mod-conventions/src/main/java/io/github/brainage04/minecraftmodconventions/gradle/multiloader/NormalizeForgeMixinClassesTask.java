package io.github.brainage04.minecraftmodconventions.gradle.multiloader;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.File;
import java.io.IOException;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.attribute.RuntimeInvisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import javax.inject.Inject;

/**
 * Copies common compiled classes for Forge while unwrapping Fabric Sponge Mixin's single-element
 * {@code @Redirect(at = { ... })} / {@code slice = { ... }} arrays into single annotations expected
 * by Forge's upstream Sponge Mixin and MixinExtras.
 */
@CacheableTask
public abstract class NormalizeForgeMixinClassesTask extends DefaultTask {
    private static final String MIXIN_DESC = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String REDIRECT_DESC = "Lorg/spongepowered/asm/mixin/injection/Redirect;";

    public NormalizeForgeMixinClassesTask() {
        setDescription("Normalizes common compiled mixin annotations for Forge's Sponge Mixin.");
    }

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getCommonClassesDirs();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @Inject
    protected abstract FileSystemOperations getFileSystem();

    @TaskAction
    void normalize() throws IOException {
        Path outRoot = getOutputDirectory().get().getAsFile().toPath();
        getFileSystem().delete(delete -> delete.delete(outRoot));
        Files.createDirectories(outRoot);
        for (File dir : getCommonClassesDirs().getFiles()) {
            if (!dir.isDirectory()) {
                continue;
            }
            Path srcRoot = dir.toPath();
            try (Stream<Path> walk = Files.walk(srcRoot)) {
                for (Path file : walk.filter(Files::isRegularFile).toList()) {
                    Path target = outRoot.resolve(srcRoot.relativize(file));
                    Files.createDirectories(target.getParent());
                    byte[] bytes = Files.readAllBytes(file);
                    if (file.getFileName().toString().endsWith(".class")) {
                        bytes = normalizeClass(bytes);
                    }
                    Files.write(target, bytes);
                }
            }
        }
    }

    private static byte[] normalizeClass(byte[] bytes) {
        ClassFile classFile = ClassFile.of();
        ClassModel model = classFile.parse(bytes);
        boolean hasMixin = model.findAttribute(Attributes.runtimeInvisibleAnnotations())
                .map(attr -> attr.annotations().stream()
                        .anyMatch(ann -> MIXIN_DESC.equals(ann.classSymbol().descriptorString())))
                .orElse(false)
                || model.findAttribute(Attributes.runtimeVisibleAnnotations())
                .map(attr -> attr.annotations().stream()
                        .anyMatch(ann -> MIXIN_DESC.equals(ann.classSymbol().descriptorString())))
                .orElse(false);
        if (!hasMixin) {
            return bytes;
        }
        AtomicBoolean changed = new AtomicBoolean(false);
        byte[] transformed = classFile.transformClass(model, ClassTransform.transformingMethods(
                (methodBuilder, element) -> {
                    if (element instanceof RuntimeVisibleAnnotationsAttribute attr) {
                        methodBuilder.with(RuntimeVisibleAnnotationsAttribute.of(
                                rewriteRedirectAnnotations(attr.annotations(), changed)));
                    } else if (element instanceof RuntimeInvisibleAnnotationsAttribute attr) {
                        methodBuilder.with(RuntimeInvisibleAnnotationsAttribute.of(
                                rewriteRedirectAnnotations(attr.annotations(), changed)));
                    } else {
                        methodBuilder.with(element);
                    }
                }
        ));
        return changed.get() ? transformed : bytes;
    }

    private static List<Annotation> rewriteRedirectAnnotations(
            List<Annotation> annotations, AtomicBoolean changed) {
        List<Annotation> updated = new ArrayList<>(annotations.size());
        for (Annotation ann : annotations) {
            if (REDIRECT_DESC.equals(ann.classSymbol().descriptorString())) {
                List<AnnotationElement> elements = new ArrayList<>(ann.elements().size());
                for (AnnotationElement el : ann.elements()) {
                    String name = el.name().stringValue();
                    if (("at".equals(name) || "slice".equals(name))
                            && el.value() instanceof AnnotationValue.OfArray array
                            && array.values().size() == 1) {
                        elements.add(AnnotationElement.of(name, array.values().getFirst()));
                        changed.set(true);
                    } else {
                        elements.add(el);
                    }
                }
                updated.add(Annotation.of(ann.classSymbol(), elements));
            } else {
                updated.add(ann);
            }
        }
        return updated;
    }
}
