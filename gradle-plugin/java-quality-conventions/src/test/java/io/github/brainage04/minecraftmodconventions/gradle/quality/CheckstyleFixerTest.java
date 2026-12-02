package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.CheckstyleFixer.Violation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CheckstyleFixerTest {
    @Test
    void insertsFinalBeforeTheTypeOfALocalAssignedLater() {
        String source = "class A {\n    int f() {\n        java.util.List<String> names;\n        int x;\n        x = 1;\n"
                + "        return x;\n    }\n}\n";

        String fixed = CheckstyleFixer.apply(source, List.of(
                new Violation(CheckstyleFixer.FINAL_LOCAL_VARIABLE, 4, 13, "Variable 'x' should be declared final."),
                new Violation(CheckstyleFixer.FINAL_LOCAL_VARIABLE, 3, 32, "Variable 'names' should be declared final.")));

        assertEquals("class A {\n    int f() {\n        final java.util.List<String> names;\n        final int x;\n"
                + "        x = 1;\n        return x;\n    }\n}\n", fixed);
    }

    @Test
    void insertsThisAndFinalAtTheReportedColumnAndSkipsWhatDoesNotMatch() {
        String source = "class A {\n\tprivate A peer;\n\tint f(int a, java.util.Map<String, Integer> b) {\n\t\treturn peer.f(a, b);\n\t}\n}\n";

        String fixed = CheckstyleFixer.apply(source, List.of(
                new Violation(CheckstyleFixer.REQUIRE_THIS, 4, 24, "Reference to instance variable 'peer' needs \"this.\"."),
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, 3, 15, "Parameter a should be final."),
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, 3, 22, "Parameter b should be final."),
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, 3, 1, "Parameter wrong should be final."),
                new Violation(CheckstyleFixer.REQUIRE_THIS, 99, 1, "Reference to instance variable 'peer' needs \"this.\".")));

        assertEquals("class A {\n\tprivate A peer;\n\tint f(final int a, final java.util.Map<String, Integer> b) {\n"
                + "\t\treturn this.peer.f(a, b);\n\t}\n}\n", fixed);
    }

    @Test
    void aSourceThatAlreadyHoldsIsNotChanged() {
        String source = "class A {\n    int f(final int a) {\n        final int x = a;\n        return x;\n    }\n}\n";

        assertEquals(source, CheckstyleFixer.apply(source, List.of(
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, 2, 11, "Parameter a should be final."),
                new Violation(CheckstyleFixer.FINAL_LOCAL_VARIABLE, 3, 19, "Variable 'x' should be declared final."))));
    }

    @Test
    void aParameterTheBodyAssignsStaysAsItIs() {
        String source = "class A {\n    int a(int count, int total, int step, int same, String text) {\n"
                + "        count += 1;\n        total++;\n        step = step + 1;\n"
                + "        if (same == 1 && text.length() >= 2) {\n            return same;\n        }\n"
                + "        return count + total + step;\n    }\n}\n";
        int line = 2;

        String fixed = CheckstyleFixer.apply(source, List.of(
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, line, 11, "Parameter count should be final."),
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, line, 22, "Parameter total should be final."),
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, line, 33, "Parameter step should be final."),
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, line, 43, "Parameter same should be final."),
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, line, 53, "Parameter text should be final.")));

        assertEquals(source.replace("int same, String text", "final int same, final String text"), fixed);
    }

    @Test
    void thisCarriesTheQualifierCheckstyleAsksFor() {
        String source = "class Outer {\n    Holder peer;\n    class Inner {\n        int v() {\n"
                + "            return peer.value;\n        }\n    }\n}\n";

        String fixed = CheckstyleFixer.apply(source, List.of(new Violation(CheckstyleFixer.REQUIRE_THIS, 5, 20,
                "Reference to instance variable 'peer' needs \"Outer.this.\".")));

        assertEquals(source.replace("return peer.value", "return Outer.this.peer.value"), fixed);
    }

    @Test
    void anEnclosingQualifierIsNotInsertedWhereAnInheritedFieldCouldBeMeant() {
        String source = "class Outer {\n    int peer;\n    class Inner extends Base {\n        int v() {\n"
                + "            return peer.value;\n        }\n    }\n}\n";
        String anonymous = "class Outer {\n    int peer;\n    Object o = new Object() {\n        int v() {\n"
                + "            return peer.value;\n        }\n    };\n}\n";
        Violation violation = new Violation(CheckstyleFixer.REQUIRE_THIS, 5, 20,
                "Reference to instance variable 'peer' needs \"Outer.this.\".");

        assertEquals(source, CheckstyleFixer.apply(source, List.of(violation)));
        assertEquals(anonymous, CheckstyleFixer.apply(anonymous, List.of(violation)));
        String annotated = "class Outer {\n    int peer;\n    Object o = new @Label(\"x\") Base() {\n        int v() {\n"
                + "            return peer.value;\n        }\n    };\n}\n";
        assertEquals(annotated, CheckstyleFixer.apply(annotated, List.of(violation)));
        String indexed = "class Outer {\n    int peer;\n    Object o = new Base(values[0]) {\n        int v() {\n"
                + "            return peer.value;\n        }\n    };\n}\n";
        assertEquals(indexed, CheckstyleFixer.apply(indexed, List.of(violation)));
    }

    @Test
    void aDeclarationWithOtherDeclaratorsIsLeftAlone() {
        String source = "class A {\n    int f() {\n        int first, second;\n        first = 1;\n"
                + "        second = 2;\n        second++;\n        return first + second;\n    }\n}\n";

        assertEquals(source, CheckstyleFixer.apply(source, List.of(
                new Violation(CheckstyleFixer.FINAL_LOCAL_VARIABLE, 3, 13, "Variable 'first' should be declared final."))));
    }

    @Test
    void aPrefixIncrementWithSpacesOrAFormerCommentStillCountsAsAnAssignment() {
        String source = "class A {\n    int f(int a, int b, int c) {\n        ++ a;\n        -- /* note */ b;\n"
                + "        return a + b + c;\n    }\n}\n";

        String fixed = CheckstyleFixer.apply(source, List.of(
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, 2, 11, "Parameter a should be final."),
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, 2, 18, "Parameter b should be final."),
                new Violation(CheckstyleFixer.FINAL_PARAMETERS, 2, 25, "Parameter c should be final.")));

        assertEquals(source.replace("int c)", "final int c)"), fixed);
    }

    @Test
    void aMutableOrUnrecognizedEnhancedForBodyIsNotFinalized() {
        String header = "class A { void run(int[] values) { for (int value : values) ";
        for (String body : List.of("{ if (values.length == 0) {} else { value++; } }",
                "{ (value)++; }", "{ ++(value); }", "value++;")) {
            String source = header + body + " } }";
            Violation violation = new Violation(CheckstyleFixer.FINAL_LOCAL_VARIABLE,
                    1, header.indexOf("value :") + 1, "Variable 'value' should be declared final.");
            assertEquals(source, CheckstyleFixer.apply(source, List.of(violation)));
        }
    }
}
