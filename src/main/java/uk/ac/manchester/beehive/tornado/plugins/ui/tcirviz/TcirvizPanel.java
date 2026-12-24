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

package uk.ac.manchester.beehive.tornado.plugins.ui.tcirviz;

import com.intellij.icons.AllIcons;
import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.SimpleToolWindowPanel;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.jcef.JBCefBrowser;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefLoadHandlerAdapter;
import org.jetbrains.annotations.NotNull;
import uk.ac.manchester.beehive.tornado.plugins.tcirviz.Tcirviz;
import uk.ac.manchester.beehive.tornado.plugins.tcirviz.TcirvizListener;
import uk.ac.manchester.beehive.tornado.plugins.tcirviz.TcirvizService;
import uk.ac.manchester.beehive.tornado.plugins.util.MessageBundle;

/** tcirviz's page in the IDE's embedded browser, with buttons to open it outside and to stop it. */
class TcirvizPanel extends SimpleToolWindowPanel {

    private static final String BLANK = "about:blank";

    private final TcirvizService service;
    private final JBCefBrowser browser = new JBCefBrowser(BLANK);

    TcirvizPanel(@NotNull Project project, @NotNull Disposable parent) {
        super(false, true);
        service = TcirvizService.getInstance(project);
        Disposer.register(parent, browser);
        browser.getJBCefClient().addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadEnd(CefBrowser cefBrowser, CefFrame frame, int httpStatusCode) {
                TcirvizService.Page page = service.page();
                if (page != null && frame.isMain() && page.url().equals(frame.getURL())) {
                    cefBrowser.executeJavaScript(Tcirviz.selectKernelScript(page.method()), page.url(), 0);
                }
            }
        }, browser.getCefBrowser());
        setContent(browser.getComponent());

        DefaultActionGroup actions = new DefaultActionGroup(
                new DumbAwareAction(MessageBundle.message("action.tornado.tcirviz.browser.text"), null, AllIcons.General.Web) {
                    @Override
                    public void actionPerformed(@NotNull AnActionEvent e) {
                        TcirvizService.Page page = service.page();
                        if (page != null) {
                            BrowserUtil.browse(page.url());
                        }
                    }
                },
                new DumbAwareAction(MessageBundle.message("action.tornado.tcirviz.stop.text"), null, AllIcons.Actions.Suspend) {
                    @Override
                    public void actionPerformed(@NotNull AnActionEvent e) {
                        service.stop();
                    }
                });
        ActionToolbar toolbar = ActionManager.getInstance().createActionToolbar("TornadoInsightCompiler", actions, false);
        toolbar.setTargetComponent(this);
        setToolbar(toolbar.getComponent());

        project.getMessageBus().connect(browser).subscribe(TcirvizListener.TOPIC, this::load);
        load();
    }

    private void load() {
        TcirvizService.Page page = service.page();
        browser.loadURL(page == null ? BLANK : page.url());
    }
}
