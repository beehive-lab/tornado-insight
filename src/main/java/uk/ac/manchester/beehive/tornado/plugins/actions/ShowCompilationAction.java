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

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import uk.ac.manchester.beehive.tornado.plugins.kernel.TornadoKernels;
import uk.ac.manchester.beehive.tornado.plugins.tcirviz.Tcirviz;
import uk.ac.manchester.beehive.tornado.plugins.tcirviz.TcirvizService;
import uk.ac.manchester.beehive.tornado.plugins.util.MessageBundle;

/**
 * <em>Show Compilation Stages</em> in the editor's context menu: opens the kernel at the caret in
 * tcirviz. Shown but disabled, saying why, for a kernel tcirviz does not list.
 */
public class ShowCompilationAction extends AnAction {

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        PsiMethod kernel = kernelAtCaret(e);
        Presentation presentation = e.getPresentation();
        presentation.setVisible(kernel != null);
        boolean shown = kernel != null && Tcirviz.canShow(kernel);
        presentation.setEnabled(shown);
        presentation.setText(MessageBundle.message(shown || kernel == null ? "action.tornado.showCompilation.text"
                : "action.tornado.showCompilation.unsupported.text"));
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        PsiMethod kernel = kernelAtCaret(e);
        Editor editor = e.getData(CommonDataKeys.EDITOR);
        VirtualFile file = e.getData(CommonDataKeys.VIRTUAL_FILE);
        if (e.getProject() != null && editor != null && file != null && kernel != null && Tcirviz.canShow(kernel)) {
            TcirvizService.getInstance(e.getProject()).show(file, editor.getDocument().getText(), kernel.getName());
        }
    }

    private static @Nullable PsiMethod kernelAtCaret(AnActionEvent e) {
        Editor editor = e.getData(CommonDataKeys.EDITOR);
        PsiFile file = e.getData(CommonDataKeys.PSI_FILE);
        if (editor == null || !(file instanceof PsiJavaFile)) {
            return null;
        }
        PsiElement element = file.findElementAt(editor.getCaretModel().getOffset());
        PsiMethod method = PsiTreeUtil.getParentOfType(element, PsiMethod.class, false);
        return method != null && TornadoKernels.isKernel(method) ? method : null;
    }
}
