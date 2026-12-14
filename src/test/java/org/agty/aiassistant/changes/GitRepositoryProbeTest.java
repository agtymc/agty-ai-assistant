package org.agty.aiassistant.changes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class GitRepositoryProbeTest {
    @TempDir Path root;
    @Test void detectsMissingRepositoryUnbornRepositoryAndNestedProject() throws Exception {
        assertEquals(GitRepositoryProbe.State.NOT_CONNECTED, GitRepositoryProbe.check(root).state());
        init("init", "--quiet", root.toString());
        assertEquals(GitRepositoryProbe.State.CONNECTED, GitRepositoryProbe.check(root).state());
        assertEquals(GitRepositoryProbe.State.CONNECTED, GitRepositoryProbe.check(Files.createDirectory(root.resolve("subproject"))).state());
    }
    @Test void recognizesGitFileAndDistinguishesUnavailableDirectory() throws Exception {
        Path tree = Files.createDirectory(root.resolve("tree"));
        init("init", "--quiet", "--separate-git-dir=" + root.resolve("metadata"), tree.toString());
        assertTrue(Files.isRegularFile(tree.resolve(".git")));
        assertEquals(GitRepositoryProbe.State.CONNECTED, GitRepositoryProbe.check(tree).state());
        assertEquals(GitRepositoryProbe.State.UNKNOWN, GitRepositoryProbe.check(root.resolve("missing")).state());
    }
    private void init(String... arguments) throws Exception {
        var command = new java.util.ArrayList<String>(); command.add("git"); command.addAll(java.util.List.of(arguments));
        var builder = new ProcessBuilder(command).directory(root.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        for (String key : new String[]{"GIT_DIR", "GIT_WORK_TREE", "GIT_COMMON_DIR", "GIT_INDEX_FILE"}) builder.environment().remove(key);
        var process = builder.start();
        try { assertTrue(process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)); assertEquals(0, process.exitValue()); }
        finally { if (process.isAlive()) process.destroyForcibly(); }
    }
}
