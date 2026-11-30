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

package uk.ac.manchester.beehive.tornado.plugins.util;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

public class TornadoNotificationsTest extends BasePlatformTestCase {

    public void testNotificationGroupIsRegistered() {
        Notification notification = TornadoNotifications.create("title", "content", NotificationType.INFORMATION);
        assertEquals(TornadoNotifications.GROUP_ID, notification.getGroupId());
    }

    public void testBrokenSdkOffersTheDownloadsPageAsAnAction() {
        Notification notification = TornadoNotifications.sdkBroken("/opt/nothing", NotificationType.WARNING);
        assertEquals(NotificationType.WARNING, notification.getType());
        assertTrue(notification.getContent(), notification.getContent().contains("TORNADOVM_HOME is set to /opt/nothing"));
        assertTrue(notification.getContent(), notification.getContent().contains("so TornadoVM comes from Maven Central instead"));
        // Links in notification content are not clickable; the page is opened from the action
        assertFalse(notification.getContent().contains("<a "));
        assertSize(1, notification.getActions());
        assertEquals("View Installation Instructions", notification.getActions().get(0).getTemplatePresentation().getText());
    }
}
