/*******************************************************************************
 * Copyright (c) 2025 Red Hat Inc. and others.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
 * which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 *
 * Contributors:
 *     Red Hat Inc. - initial API and implementation
 *******************************************************************************/
package com.redhat.devtools.lsp4ij.internal.telemetry;

import com.intellij.diagnostic.AbstractMessage;
import com.intellij.openapi.diagnostic.ErrorReportSubmitter;
import com.intellij.openapi.diagnostic.IdeaLoggingEvent;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.diagnostic.SubmittedReportInfo;
import com.intellij.util.Consumer;
import com.posthog.server.PostHogInterface;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.*;

/**
 * IDE error handler of the plugin: when the IDE catches an uncaught exception of LSP4IJ,
 * the user can report it from the IDE error dialog, which sends it to PostHog Error Tracking.
 * Nothing is sent unless the user clicks the report button.
 */
public class PostHogErrorReportSubmitter extends ErrorReportSubmitter {

    private static final Logger LOGGER = Logger.getInstance(PostHogErrorReportSubmitter.class);

    @Override
    public @NotNull String getReportActionText() {
        return "Report to LSP4IJ";
    }

    @Override
    public @NotNull String getPrivacyNoticeText() {
        return "Reporting sends the original error message and stack trace, which can contain file paths, " +
                "to PostHog. Your comment is not sent.";
    }

    @Override
    public boolean submit(IdeaLoggingEvent @NotNull [] events,
                          @Nullable String additionalInfo,
                          @NotNull Component parentComponent,
                          @NotNull Consumer<? super SubmittedReportInfo> consumer) {
        boolean submitted = capture(events);
        consumer.consume(new SubmittedReportInfo(submitted ?
                SubmittedReportInfo.SubmissionStatus.NEW_ISSUE :
                SubmittedReportInfo.SubmissionStatus.FAILED));
        return submitted;
    }

    private static boolean capture(IdeaLoggingEvent @NotNull [] events) {
        try {
            PostHogInterface posthog = PostHogManager.instance().getClient();
            if (posthog == null) {
                return false;
            }
            boolean captured = false;
            for (IdeaLoggingEvent event : events) {
                // The throwable of the event can be rebuilt from text by the IDE, prefer the original one
                Throwable throwable = event.getData() instanceof AbstractMessage message ?
                        message.getThrowable() :
                        event.getThrowable();
                if (throwable != null) {
                    posthog.captureException(throwable);
                    captured = true;
                }
            }
            return captured;
        } catch (RuntimeException e) {
            LOGGER.warn("Cannot report the error to PostHog", e);
            return false;
        }
    }
}
