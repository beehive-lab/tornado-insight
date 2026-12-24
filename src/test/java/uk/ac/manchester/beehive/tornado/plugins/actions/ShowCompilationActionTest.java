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

package uk.ac.manchester.beehive.tornado.plugins.actions;

import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.Presentation;
import uk.ac.manchester.beehive.tornado.plugins.TornadoTestCase;

import java.util.Arrays;

/**
 * Which methods <em>Show Compilation Stages</em> is offered on.
 */
public class ShowCompilationActionTest extends TornadoTestCase {

    private static final String OFFERED = "Show Compilation Stages";
    private static final String UNSUPPORTED = "Show Compilation Stages (needs a static void kernel of the file's main class)";
    private static final String LOOP = "{ for (@uk.ac.manchester.tornado.api.annotations.Parallel int i = 0; i < a.length; i++) { a<caret>[i] = i; } }";

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        addTornadoApi();
    }

    private void check(String source, boolean visible, boolean enabled, String text) {
        myFixture.configureByText("Kernels.java", source);
        Presentation presentation = myFixture.testAction(new ShowCompilationAction() {
            @Override
            public void actionPerformed(@org.jetbrains.annotations.NotNull com.intellij.openapi.actionSystem.AnActionEvent e) {
                // Only the presentation is tested: the action itself starts a process
            }
        });
        assertEquals(source, visible, presentation.isVisible());
        assertEquals(source, enabled, presentation.isEnabled());
        if (visible) {
            assertEquals(text, presentation.getText());
        }
    }

    public void testOfferedOnAKernel() {
        check("public class Kernels { public static void fill(int[] a) " + LOOP + " }", true, true, OFFERED);
        check("class Kernels { static void fill(uk.ac.manchester.tornado.api.KernelContext c, int[] a) { a<caret>[0] = 1; } }", true, true, OFFERED);
    }

    public void testHiddenElsewhere() {
        check("public class Kernels { static void fill(int[] a) { a<caret>[0] = 1; } }", false, false, null);
        check("public class Kernels { int f<caret>ield; }", false, false, null);
    }

    public void testDisabledOnKernelsTcirvizDoesNotList() {
        check("public class Kernels { void fill(int[] a) " + LOOP + " }", true, false, UNSUPPORTED);
        check("public class Kernels { static int fill(int[] a) " + LOOP + " }", true, false, UNSUPPORTED);
        check("public class Kernels { static class Inner { static void fill(int[] a) " + LOOP + " } }", true, false, UNSUPPORTED);
        check("class Other { static void fill(int[] a) " + LOOP + " } public class Kernels { }", true, false, UNSUPPORTED);
    }

    public void testInTheEditorMenu() {
        ActionManager actions = ActionManager.getInstance();
        ActionGroup menu = (ActionGroup) actions.getAction("EditorPopupMenu");
        assertTrue(Arrays.asList(((DefaultActionGroup) menu).getChildActionsOrStubs()).stream()
                .anyMatch(action -> "tornado.showCompilation".equals(actions.getId(action))));
        assertEquals(OFFERED, actions.getAction("tornado.showCompilation").getTemplatePresentation().getText());
    }
}
