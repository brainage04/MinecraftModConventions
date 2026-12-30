package io.github.brainage04.minecraftmodconventions.gradle.quality;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;

import java.nio.file.Path;
import java.util.List;

/** Only diagnose shortcuts in a lexical scene. Runtime R20 checks helpers and branches at the actual action. */
final class FilmActionCheck extends TreeScanner<Void, Boolean> {
    private static final String MMC = "io.github.brainage04.minecraftmodconventions.";
    private static final String AIM = "Aim with ClientGameTestPlayerActions.lookAtBlock, then useOnBlock or mine";
    private static final String TYPE = "Type the command with ClientGameTestCommands.typeCommand";
    private final CompilationUnitTree unit;
    private final SourcePositions positions;
    private final Path path;
    private final List<String> hits;

    FilmActionCheck(CompilationUnitTree unit, SourcePositions positions, Path path, List<String> hits) {
        this.unit = unit;
        this.positions = positions;
        this.path = path;
        this.hits = hits;
    }

    @Override
    public Void visitBlock(BlockTree block, Boolean filmed) {
        for (StatementTree statement : block.getStatements()) {
            scan(statement, filmed);
            if (statement instanceof ExpressionStatementTree expression
                    && expression.getExpression() instanceof MethodInvocationTree call) {
                String method = call.getMethodSelect().toString();
                if (matches(method, "ClientGameTestStages.markStage") || matches(method, "ClientGameTestRecorder.showStep")
                        || matches(method, "ClientGameTestRecorder.showStepAndHold")) {
                    filmed = true;
                } else if (matches(method, "ClientGameTestStages.endStage") || matches(method, "ClientGameTestStages.endScenario")
                        || matches(method, "ClientGameTestRecorder.stopRecording")) {
                    filmed = false;
                }
            }
        }
        return null;
    }

    private boolean matches(String method, String api) {
        if (method.equals(api) || method.equals(MMC + api)) {
            return true;
        }
        if (!method.equals(api.substring(api.lastIndexOf('.') + 1))) {
            return false;
        }
        for (ImportTree entry : unit.getImports()) {
            if (entry.isStatic()) {
                String name = entry.getQualifiedIdentifier().toString();
                if (name.equals(MMC + api) || name.equals(MMC + api.substring(0, api.lastIndexOf('.') + 1) + "*")) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public Void visitMethodInvocation(MethodInvocationTree call, Boolean filmed) {
        if (filmed) {
            String method = call.getMethodSelect().toString();
            if (matches(method, "ClientGameTestCommands.runCommand") || method.endsWith(".sendCommand")
                    || method.endsWith(".sendUnsignedCommand") || method.endsWith(".sendUnattendedCommand")
                    || method.endsWith(".sendChatCommand") || (method.endsWith(".sendChatMessage")
                    && !call.getArguments().isEmpty() && call.getArguments().getFirst() instanceof LiteralTree literal
                    && literal.getValue() instanceof String text && text.startsWith("/"))) {
                report(call, TYPE);
            } else if (method.endsWith(".useItemOn") || method.endsWith(".interactBlock")
                    || method.endsWith(".startDestroyBlock") || method.endsWith(".onPlayerRightClick")
                    || method.endsWith(".processRightClickBlock")) {
                report(call, AIM);
            } else if ((method.endsWith(".setScreen") || method.endsWith(".displayGuiScreen")) && call.getArguments().size() == 1) {
                Tree screen = call.getArguments().getFirst();
                if (screen instanceof LambdaExpressionTree lambda) {
                    screen = lambda.getBody();
                }
                if (screen instanceof NewClassTree menu) {
                    report(call, "Navigate to " + menu.getIdentifier() + " with player keys and ClientGameTestMouse.click");
                }
            } else if (method.endsWith(".clickScreenButton") || method.endsWith(".tryClickScreenButton")) {
                report(call, "Move the cursor and click the button with ClientGameTestMouse.click");
            }
        }
        return super.visitMethodInvocation(call, filmed);
    }

    @Override
    public Void visitAssignment(AssignmentTree assignment, Boolean filmed) {
        if (filmed && assignment.getVariable() instanceof MemberSelectTree field
                && (field.getIdentifier().contentEquals("hitResult") || field.getIdentifier().contentEquals("crosshairTarget"))) {
            report(assignment, AIM);
        }
        return super.visitAssignment(assignment, filmed);
    }

    private void report(Tree tree, String guidance) {
        long line = unit.getLineMap().getLineNumber(positions.getStartPosition(unit, tree));
        hits.add(path + ":" + line + ": R20: " + guidance + ". Do setup outside the scene.");
    }
}
