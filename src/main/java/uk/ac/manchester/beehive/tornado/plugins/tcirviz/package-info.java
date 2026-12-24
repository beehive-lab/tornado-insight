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

/**
 * The viewer of a kernel's compilation: <a href="https://github.com/mikepapadim/tornadovm-tcirviz">tcirviz</a>,
 * the explorer for TC, TornadoVM's kernel compiler.
 * <p>
 * {@link Tcirviz} finds the tcirviz jar and builds its command line; {@link TcirvizService} runs it for a
 * project, one process at a time, and says when its page changes. The page itself is shown by
 * {@code ui.tcirviz}, or in the external browser.
 * </p>
 */
package uk.ac.manchester.beehive.tornado.plugins.tcirviz;
