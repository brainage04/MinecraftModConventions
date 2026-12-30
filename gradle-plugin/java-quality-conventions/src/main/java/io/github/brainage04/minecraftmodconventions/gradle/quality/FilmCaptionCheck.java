package io.github.brainage04.minecraftmodconventions.gradle.quality;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import io.github.brainage04.minecraftmodconventions.CaptionNumbers;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class FilmCaptionCheck extends TreeScanner<Void, Void> {
    private static final Pattern FORMAT = Pattern.compile("%(?:\\d+\\$)?[-#+ 0,(<]*\\d*(?:\\.\\d+)?[tT]?[a-zA-Z%]");
    private final CompilationUnitTree unit;
    private final SourcePositions positions;
    private final Path path;
    private final List<String> hits;

    private FilmCaptionCheck(final CompilationUnitTree unit, final SourcePositions positions,
                             final Path root, final List<String> hits) {
        this.unit = unit;
        this.positions = positions;
        this.path = root.relativize(Path.of(unit.getSourceFile().toUri()));
        this.hits = hits;
    }

    static List<String> scan(final Path root, final List<File> films) throws IOException {
        if (films.isEmpty()) {
            return List.of();
        }
        final List<String> hits = new ArrayList<>();
        final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        try (final StandardJavaFileManager files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            final JavacTask parser = (JavacTask) compiler.getTask(null, files, null, List.of("-proc:none"), null,
                    files.getJavaFileObjectsFromFiles(films));
            final SourcePositions positions = Trees.instance(parser).getSourcePositions();
            for (final CompilationUnitTree unit : parser.parse()) {
                FilmCaptionCheck captions = new FilmCaptionCheck(unit, positions, root, hits);
                captions.scan(unit, null);
                new FilmActionCheck(unit, positions, captions.path, hits).scan(unit, false);
            }
        }
        return hits;
    }

    @Override
    public Void visitMethodInvocation(final MethodInvocationTree call, final Void unused) {
        final List<? extends ExpressionTree> args = call.getArguments();
        final String method = call.getMethodSelect().toString();
        final String prefix = "io.github.brainage04.minecraftmodconventions.";
        if (method.contains(".")) {
            this.checkCall(method.startsWith(prefix) ? method.substring(prefix.length()) : method, args);
        } else {
            for (final ImportTree entry : this.unit.getImports()) {
                final String name = entry.getQualifiedIdentifier().toString();
                if (entry.isStatic() && name.endsWith("." + method)) {
                    if (name.startsWith(prefix)) {
                        this.checkCall(name.substring(prefix.length()), args);
                    }
                    return super.visitMethodInvocation(call, unused);
                }
            }
            for (final ImportTree entry : this.unit.getImports()) {
                final String name = entry.getQualifiedIdentifier().toString();
                if (entry.isStatic() && name.startsWith(prefix) && name.endsWith(".*")
                        && this.checkCall(name.substring(prefix.length(), name.length() - 1) + method, args)) {
                    break;
                }
            }
        }
        return super.visitMethodInvocation(call, unused);
    }

    private boolean checkCall(final String method, final List<? extends ExpressionTree> args) {
        switch (method) {
            case "ClientGameTestRecorder.showStep" -> this.check(args, 2, args.size());
            case "ClientGameTestRecordingHud.showStep" -> this.check(args, 1, args.size());
            case "ClientGameTestRecorder.showStepAndHold" -> this.check(args, 2, args.size() - 1);
            case "FilmMeasurements.showValue" -> this.check(args, 2, args.size() - 2);
            case "FilmMeasurements.click", "FilmMeasurements.measure" -> this.check(args, 2, 3);
            default -> {
                return false;
            }
        }
        return true;
    }

    private void check(final List<? extends ExpressionTree> args, final int first, final int end) {
        for (int index = first; index < end && index < args.size(); index++) {
            this.check(args.get(index));
        }
    }

    private void check(final ExpressionTree text) {
        if (text instanceof LiteralTree literal && literal.getValue() != null
                && CaptionNumbers.NUMBER.matcher(literal.getValue().toString()).find()) {
            final long line = this.unit.getLineMap().getLineNumber(this.positions.getStartPosition(this.unit, text));
            this.hits.add(this.path + ":" + line + ": Use FilmMeasurements for a measured caption: " + literal.getValue());
        } else if (text instanceof BinaryTree sum && text.getKind() == Tree.Kind.PLUS) {
            this.check(sum.getLeftOperand());
            this.check(sum.getRightOperand());
        } else if (text instanceof UnaryTree unary) {
            this.check(unary.getExpression());
        } else if (text instanceof MethodInvocationTree call && call.getMethodSelect() instanceof MemberSelectTree select) {
            final List<? extends ExpressionTree> args = call.getArguments();
            if (select.getIdentifier().contentEquals("formatted")) {
                this.checkFormat(select.getExpression());
                this.check(args, 0, args.size());
            } else if (select.toString().equals("String.format") && !args.isEmpty()) {
                final int index = args.size() > 1 && args.getFirst().toString().startsWith("Locale.") ? 1 : 0;
                this.checkFormat(args.get(index));
                this.check(args, index + 1, args.size());
            }
        } else if (text instanceof ParenthesizedTree group) {
            this.check(group.getExpression());
        } else if (text instanceof ConditionalExpressionTree choice) {
            this.check(choice.getTrueExpression());
            this.check(choice.getFalseExpression());
        }
    }

    private void checkFormat(final ExpressionTree format) {
        if (format instanceof LiteralTree literal && literal.getValue() instanceof String text
                && !CaptionNumbers.NUMBER.matcher(FORMAT.matcher(text).replaceAll(" ")).find()) {
            return;
        }
        this.check(format);
    }
}
