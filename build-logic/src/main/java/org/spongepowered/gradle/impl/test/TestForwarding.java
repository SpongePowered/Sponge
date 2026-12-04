/*
 * This file is part of Sponge, licensed under the MIT License (MIT).
 *
 * Copyright (c) SpongePowered <https://www.spongepowered.org>
 * Copyright (c) contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package org.spongepowered.gradle.impl.test;

import org.gradle.api.Action;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.internal.tasks.testing.filter.DefaultTestFilter;
import org.gradle.api.specs.Spec;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.testing.Test;
import org.gradle.language.base.plugins.LifecycleBasePlugin;

public class TestForwarding {

    // IntelliJ runs a test through a Test task of the project that owns its sources, else with its own launcher,
    // which can't boot the game. This one covers the common gametests for one platform, so IntelliJ asks which
    // platform to run on, but runs nothing itself: it hands its test selection to the platform's gameTest.
    public static void registerForwardTask(final Project targetPlatform, final TaskProvider<Test> targetTask, final String forwardTaskName, final SourceSet forwardTaskSourceSet) {
        final Project parent = targetPlatform.getParent();
        parent.getTasks().register(forwardTaskName, Test.class, forward -> {
            forward.setGroup(LifecycleBasePlugin.VERIFICATION_GROUP);
            forward.setDescription("Forwards the selected common tests on " + targetPlatform.getName());
            forward.setTestClassesDirs(forwardTaskSourceSet.getOutput().getClassesDirs());
            forward.exclude("**/*");
            forward.setClasspath(parent.files()); // runs nothing itself
            forward.getFilter().setFailOnNoMatchingTests(false);
            forward.dependsOn(targetTask);
            targetTask.configure(test -> {
                // The selection isn't an input of the platform task, so it must not be skipped as up to date for this one
                test.getOutputs().upToDateWhen(new NotRunFor(forward));
                test.doFirst(new CopySelection(forward));
            });
        });
    }

    private static final class NotRunFor implements Spec<Task> {
        private final Task forward;

        NotRunFor(final Task forward) {
            this.forward = forward;
        }

        @Override
        public boolean isSatisfiedBy(final Task task) {
            return !task.getProject().getGradle().getTaskGraph().hasTask(this.forward);
        }
    }

    // Copied as the platform task starts, since IntelliJ selects tests through the tooling API's TestLauncher, which
    // only sets the forwarding task's filter once the task graph is final. Gradle has no public way to hand it on.
    private static final class CopySelection implements Action<Task> {
        private final Test forward;

        CopySelection(final Test forward) {
            this.forward = forward;
        }

        @Override
        public void execute(final Task task) {
            final DefaultTestFilter from = (DefaultTestFilter) this.forward.getFilter();
            final DefaultTestFilter to = (DefaultTestFilter) ((Test) task).getFilter();
            to.setCommandLineIncludePatterns(from.getCommandLineIncludePatterns());
            from.getIncludePatterns().forEach(to::includeTestsMatching);
        }
    }
}
