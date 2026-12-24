/*
 * Copyright (c) 2026, APT Group, Department of Computer Science,
 *  The University of Manchester.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package uk.ac.manchester.beehive.tornado.plugins.tcirviz;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.OSProcessHandler;
import com.intellij.execution.process.ProcessAdapter;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.ide.BrowserUtil;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.JavaSdkVersion;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.OrderEnumerator;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ui.jcef.JBCefApp;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import uk.ac.manchester.beehive.tornado.plugins.dynamic.run.TornadoToolchain;
import uk.ac.manchester.beehive.tornado.plugins.dynamic.run.TornadoToolchain.JdkCheck;
import uk.ac.manchester.beehive.tornado.plugins.dynamic.run.TornadoToolchain.JdkFit;
import uk.ac.manchester.beehive.tornado.plugins.sdk.MavenTornado;
import uk.ac.manchester.beehive.tornado.plugins.sdk.TornadoSdk;
import uk.ac.manchester.beehive.tornado.plugins.util.MessageBundle;
import uk.ac.manchester.beehive.tornado.plugins.util.TornadoNotifications;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs tcirviz for a project and shows its page, in the tool window or, where the IDE has no embedded
 * browser, in the external one. One process runs at a time: tcirviz reads its file when it starts, so
 * showing another kernel replaces it. It stops with the project.
 */
@Service(Service.Level.PROJECT)
public final class TcirvizService implements Disposable {

    /** Id of the tool window; kept here so that this package does not depend on ui. */
    public static final String TOOL_WINDOW_ID = "TornadoVM Compiler";

    private static final Logger LOG = Logger.getInstance(TcirvizService.class);
    private static final int START_TIMEOUT_MS = 30 * 1000;
    private static final int STOP_TIMEOUT_MS = 2 * 1000;
    // The page keeps its settings per address, so the project keeps its port
    private static final String PORT_PROPERTY = "uk.ac.manchester.beehive.tornado.tcirviz.port";

    /**
     * What is shown.
     *
     * @param url    the page's address
     * @param method the kernel to select in it
     */
    public record Page(@NotNull String url, @NotNull String method) {
    }

    /** Why tcirviz cannot be shown, in a sentence for the user. */
    private static final class UnavailableException extends Exception {
        UnavailableException(String message) {
            super(message);
        }
    }

    private final Project project;
    // Guarded by this
    private @Nullable Run current;
    private boolean disposed;

    public TcirvizService(Project project) {
        this.project = project;
    }

    public static @NotNull TcirvizService getInstance(@NotNull Project project) {
        return project.getService(TcirvizService.class);
    }

    /** The page being shown, or {@code null} if tcirviz is not running. */
    public synchronized @Nullable Page page() {
        return current == null ? null : current.page;
    }

    /**
     * Shows the kernel {@code method} of {@code file}, starting tcirviz in the background.
     *
     * @param text the file's text, with the changes that are not saved yet
     */
    public void show(@NotNull VirtualFile file, @NotNull String text, @NotNull String method) {
        new Task.Backgroundable(project, MessageBundle.message("tcirviz.progress.title"), true) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                try {
                    start(file, text, method, indicator);
                } catch (UnavailableException e) {
                    notifyProblem(e.getMessage());
                } catch (IOException | ExecutionException e) {
                    LOG.warn("Could not start tcirviz", e);
                    notifyProblem(MessageBundle.message("tcirviz.error.start", String.valueOf(e.getMessage())));
                }
            }
        }.queue();
    }

    private void start(VirtualFile file, String text, String method, ProgressIndicator indicator)
            throws UnavailableException, IOException, ExecutionException {
        TornadoToolchain toolchain = toolchain();
        checkTornado(toolchain, indicator);
        Path jar = jar(toolchain.sdk());
        if (jar == null) {
            throw new UnavailableException(MessageBundle.message("tcirviz.error.noJar", toolchain.describe()));
        }
        List<String> tornadoJars = toolchain.downloadedClasspath(indicator);

        List<List<String>> paths = ReadAction.compute(() -> projectPaths(file));
        Path workDir = FileUtil.createTempDirectory("tornado-insight-tcirviz", null, false).toPath();
        Run run = null;
        boolean shown = false;
        try {
            Path source = Files.writeString(workDir.resolve(file.getName()), text);
            stop(); // before the new one starts, to free the port
            int port = PropertiesComponent.getInstance(project).getInt(PORT_PROPERTY, 0);
            run = new Run(Tcirviz.command(toolchain, tornadoJars, jar, source, port, paths.get(0), paths.get(1))
                    .withWorkDirectory(workDir.toFile()).createProcess(), workDir, toolchain.describe(), jar);
            String url = run.awaitUrl(indicator);
            run.page = new Page(url, method);
            PropertiesComponent.getInstance(project).setValue(PORT_PROPERTY, Tcirviz.port(url), 0);
            Run replaced;
            synchronized (this) {
                if (disposed) {
                    return;
                }
                replaced = current;
                current = run;
            }
            if (replaced != null) {
                replaced.stop();
            }
            shown = true;
        } finally {
            if (run == null) {
                FileUtil.delete(workDir.toFile()); // otherwise deleted when the process ends
            } else if (!shown) {
                run.stop();
            }
        }
        ApplicationManager.getApplication().invokeLater(this::showPage, project.getDisposed());
    }

    private TornadoToolchain toolchain() throws UnavailableException {
        Sdk jdk = ReadAction.compute(() -> ProjectRootManager.getInstance(project).getProjectSdk());
        JavaSdkVersion version = jdk == null ? null : JavaSdkVersion.fromVersionString(jdk.getVersionString());
        if (jdk == null || jdk.getHomePath() == null || version == null || version.compareTo(JavaSdkVersion.JDK_21) < 0) {
            throw new UnavailableException(MessageBundle.message("tcirviz.error.noJdk"));
        }
        return TornadoToolchain.forProject(project, jdk.getHomePath(), version.getMaxLanguageLevel().toJavaVersion().feature);
    }

    /** The user's tcirviz jar, or else the one the plugin ships for the TornadoVM in use. */
    private static @Nullable Path jar(@Nullable TornadoSdk sdk) {
        Path installed = Tcirviz.installedJar(sdk == null ? null : sdk.home(), TornadoSdk.childEnvironment());
        if (installed != null) {
            return installed;
        }
        String release = sdk == null ? MavenTornado.RELEASE : Tcirviz.release(sdk.apiJar());
        // <plugin>/lib/TornadoInsight-<version>.jar; the build puts tcirviz's jars in <plugin>/tcirviz
        String pluginJar = PathManager.getJarPathForClass(TcirvizService.class);
        return release == null || pluginJar == null ? null
                : Tcirviz.bundledJar(Path.of(pluginJar).resolveSibling(Path.of("..", "tcirviz")).normalize(), release);
    }

    private static void checkTornado(TornadoToolchain toolchain, ProgressIndicator indicator) throws UnavailableException {
        if (toolchain.sdk() != null && toolchain.sdk().findJar("tc-runtime") == null) {
            throw new UnavailableException(MessageBundle.message("tcirviz.error.noCompiler", toolchain.describe()));
        }
        // A GraalVM JDK is fine here: only TornadoVM's own launch flags clash with it
        JdkCheck check = toolchain.checkJdk(indicator);
        if (check.fit() == JdkFit.INCOMPATIBLE || check.fit() == JdkFit.UNKNOWN) {
            throw new UnavailableException(MessageBundle.message("tcirviz.error.jdk", String.valueOf(check.problem(toolchain))));
        }
    }

    // The classpath and the source folders of the file's module, for the project classes the kernel uses
    private List<List<String>> projectPaths(VirtualFile file) {
        Module module = file.isValid() ? ModuleUtilCore.findModuleForFile(file, project) : null;
        if (module == null) {
            return List.of(List.of(), List.of());
        }
        List<String> classpath = OrderEnumerator.orderEntries(module).recursively().withoutSdk().getPathsList().getPathList();
        List<String> sources = Arrays.stream(ModuleRootManager.getInstance(module).getSourceRoots())
                .filter(VirtualFile::isInLocalFileSystem)
                .map(VirtualFile::getPath)
                .toList();
        return List.of(List.copyOf(classpath), sources);
    }

    private void showPage() {
        Page page = page();
        if (page == null) {
            return;
        }
        ToolWindow toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID);
        if (toolWindow != null && JBCefApp.isSupported()) {
            toolWindow.setAvailable(true);
            toolWindow.activate(null);
            pageChanged();
            return;
        }
        BrowserUtil.browse(page.url());
        Notification notification = TornadoNotifications.create(MessageBundle.message("tcirviz.external.title"),
                MessageBundle.message("tcirviz.external.content", page.url(), page.method()), NotificationType.INFORMATION);
        notification.addAction(NotificationAction.createSimpleExpiring(MessageBundle.message("action.tornado.tcirviz.stop.text"), this::stop));
        notification.notify(project);
    }

    /** Stops tcirviz, if it is running, and hides its tool window. */
    public void stop() {
        Run run;
        synchronized (this) {
            run = current;
            current = null;
        }
        if (run != null) {
            run.stop();
            ApplicationManager.getApplication().invokeLater(this::pageGone, project.getDisposed());
        }
    }

    // A new page may have replaced the one that is gone by the time this runs
    private void pageGone() {
        if (page() != null) {
            return;
        }
        pageChanged();
        ToolWindow toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID);
        if (toolWindow != null) {
            toolWindow.setAvailable(false);
        }
    }

    private void pageChanged() {
        project.getMessageBus().syncPublisher(TcirvizListener.TOPIC).pageChanged();
    }

    private void notifyProblem(String content) {
        Notification notification = TornadoNotifications.create(MessageBundle.message("tcirviz.error.title"), content, NotificationType.ERROR);
        notification.addAction(NotificationAction.createSimple(MessageBundle.message("tcirviz.action.instructions"),
                () -> BrowserUtil.browse(Tcirviz.REPOSITORY_URL + "#install")));
        notification.notify(project);
    }

    @Override
    public void dispose() {
        Run run;
        synchronized (this) {
            disposed = true;
            run = current;
            current = null;
        }
        if (run != null) {
            run.stop();
        }
    }

    /** One tcirviz process. */
    private final class Run {

        private final OSProcessHandler handler;
        private final String tornado;
        private final Path jar;
        private final CompletableFuture<String> url = new CompletableFuture<>();
        private final StringBuffer output = new StringBuffer();
        private final StringBuffer errors = new StringBuffer();
        private volatile @Nullable Page page;
        private volatile boolean stopped;
        private boolean mismatchReported;

        Run(Process process, Path workDir, String tornado, Path jar) {
            this.tornado = tornado;
            this.jar = jar;
            handler = new OSProcessHandler(process, "tcirviz");
            handler.addProcessListener(new ProcessAdapter() {
                @Override
                public void onTextAvailable(@NotNull ProcessEvent event, @NotNull Key type) {
                    if (type == ProcessOutputTypes.STDERR) {
                        error(event.getText());
                    } else if (type == ProcessOutputTypes.STDOUT && !url.isDone()) {
                        String found = Tcirviz.url(output.append(event.getText()).toString());
                        if (found != null) {
                            url.complete(found);
                        }
                    }
                }

                @Override
                public void processTerminated(@NotNull ProcessEvent event) {
                    FileUtil.delete(workDir.toFile());
                    terminated(event.getExitCode());
                }
            });
            handler.startNotify();
        }

        private void error(String text) {
            LOG.info("tcirviz: " + text.stripTrailing());
            if (errors.length() < 10_000) {
                errors.append(text);
            }
            // It starts, and fails when it first compiles: the page would only show a failed request
            if (!mismatchReported && !stopped && Tcirviz.isVersionMismatch(text)) {
                mismatchReported = true;
                notifyProblem(MessageBundle.message("tcirviz.error.mismatch", jar, tornado));
            }
        }

        private void terminated(int exitCode) {
            String reason = errors.toString().strip().lines().findFirst().orElse(MessageBundle.message("tcirviz.error.exitCode", exitCode));
            url.completeExceptionally(new IOException(reason));
            boolean shown;
            synchronized (TcirvizService.this) {
                shown = current == this;
                if (shown) {
                    current = null;
                }
            }
            if (shown && !stopped) {
                notifyProblem(MessageBundle.message("tcirviz.error.stopped", reason));
                ApplicationManager.getApplication().invokeLater(TcirvizService.this::pageGone, project.getDisposed());
            }
        }

        String awaitUrl(ProgressIndicator indicator) throws IOException {
            long deadline = System.currentTimeMillis() + START_TIMEOUT_MS;
            while (System.currentTimeMillis() < deadline) {
                indicator.checkCanceled();
                try {
                    return url.get(100, TimeUnit.MILLISECONDS);
                } catch (TimeoutException ignored) {
                    // Not yet
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                } catch (java.util.concurrent.ExecutionException e) {
                    throw new IOException(e.getCause().getMessage(), e.getCause());
                }
            }
            throw new IOException(MessageBundle.message("tcirviz.error.timeout", START_TIMEOUT_MS / 1000));
        }

        void stop() {
            stopped = true;
            handler.destroyProcess();
            if (!ApplicationManager.getApplication().isDispatchThread()) {
                handler.waitFor(STOP_TIMEOUT_MS);
            }
        }
    }
}
