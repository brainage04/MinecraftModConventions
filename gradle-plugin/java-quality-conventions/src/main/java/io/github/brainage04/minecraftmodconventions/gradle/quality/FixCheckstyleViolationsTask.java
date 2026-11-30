package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.CheckstyleFixer.Violation;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Inserts the {@code final} and {@code this.} that Checkstyle reports as missing, in the XML reports it reads. It
 * runs after the OpenRewrite recipes of {@code fixStyle}, and what it leaves is what a person has to change.
 */
@DisableCachingByDefault(because = "It rewrites the sources the reports name; there is no output to cache.")
public abstract class FixCheckstyleViolationsTask extends DefaultTask {
    /** Checkstyle XML reports; one that does not exist, because its source set has no sources, is skipped. */
    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getReports();

    @TaskAction
    public void fix() throws Exception {
        int files = 0;
        for (File report : getReports().getFiles()) {
            if (!report.isFile()) {
                continue;
            }
            NodeList reported = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                    .parse(report).getElementsByTagName("file");
            for (int index = 0; index < reported.getLength(); index++) {
                Element element = (Element) reported.item(index);
                if (fixFile(Path.of(element.getAttribute("name")), violations(element))) {
                    files++;
                }
            }
        }
        getLogger().lifecycle("fixStyle inserted final and this. into {} file(s) that the recipes left", files);
    }

    private static List<Violation> violations(Element file) {
        List<Violation> violations = new ArrayList<>();
        NodeList errors = file.getElementsByTagName("error");
        for (int index = 0; index < errors.getLength(); index++) {
            Element error = (Element) errors.item(index);
            String source = error.getAttribute("source");
            String check = source.substring(source.lastIndexOf('.') + 1);
            if (CheckstyleFixer.fixes(check) && !error.getAttribute("column").isEmpty()) {
                violations.add(new Violation(check, Integer.parseInt(error.getAttribute("line")),
                        Integer.parseInt(error.getAttribute("column")), error.getAttribute("message")));
            }
        }
        return violations;
    }

    private static boolean fixFile(Path path, List<Violation> violations) throws IOException {
        if (violations.isEmpty() || !Files.isRegularFile(path)) {
            return false;
        }
        String source = Files.readString(path, StandardCharsets.UTF_8);
        String fixed = CheckstyleFixer.apply(source, violations);
        if (fixed.equals(source)) {
            return false;
        }
        Files.writeString(path, fixed, StandardCharsets.UTF_8);
        return true;
    }
}
