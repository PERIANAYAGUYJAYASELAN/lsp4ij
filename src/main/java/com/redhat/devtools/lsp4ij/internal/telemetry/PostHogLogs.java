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

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.logs.LogRecordBuilder;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.export.BatchLogRecordProcessor;
import io.opentelemetry.sdk.resources.Resource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * Application service which exports dedicated log lines to PostHog Logs with OpenTelemetry.
 * Only the lines written with {@link #emit} are exported, never the IDE logs.
 * The global OpenTelemetry instance of the IDE is not used.
 */
public class PostHogLogs implements Disposable {

    private static final Logger LOGGER = Logger.getInstance(PostHogLogs.class);

    private final SdkLoggerProvider loggerProvider;

    public PostHogLogs() {
        loggerProvider = createLoggerProvider();
    }

    /**
     * Emits a log line, only if the user opted in to telemetry.
     *
     * @param severity   the log severity
     * @param message    the log message, which must not contain any personal data
     * @param attributes the log attributes, which must not contain any personal data
     */
    public static void emit(@NotNull Severity severity,
                            @NotNull String message,
                            @NotNull Map<String, String> attributes) {
        try {
            if (!PostHogManager.isTelemetryAllowed()) {
                return;
            }
            SdkLoggerProvider provider = ApplicationManager.getApplication().getService(PostHogLogs.class).loggerProvider;
            if (provider == null) {
                return;
            }
            LogRecordBuilder record = provider.get("lsp4ij.posthog")
                    .logRecordBuilder()
                    .setSeverity(severity)
                    .setSeverityText(severity.name())
                    .setBody(message);
            attributes.forEach((key, value) -> record.setAttribute(AttributeKey.stringKey(key), value));
            record.emit();
        } catch (Exception | LinkageError e) {
            LOGGER.debug("Cannot emit PostHog log", e);
        }
    }

    private static @Nullable SdkLoggerProvider createLoggerProvider() {
        Properties properties = PostHogManager.loadProperties();
        String projectToken = PostHogManager.getValue(properties, "projectToken", "POSTHOG_PROJECT_TOKEN");
        String host = PostHogManager.getValue(properties, "host", "POSTHOG_HOST");
        if (projectToken == null || host == null) {
            return null;
        }
        OtlpHttpLogRecordExporter exporter = OtlpHttpLogRecordExporter.builder()
                .setEndpoint(host.replaceAll("/+$", "") + "/i/v1/logs")
                .addHeader("Authorization", "Bearer " + projectToken)
                .setTimeout(Duration.ofSeconds(5))
                .build();
        return SdkLoggerProvider.builder()
                .setResource(Resource.getDefault().merge(Resource.create(
                        Attributes.of(AttributeKey.stringKey("service.name"), "lsp4ij"))))
                .addLogRecordProcessor(BatchLogRecordProcessor.builder(exporter).build())
                .build();
    }

    @Override
    public void dispose() {
        if (loggerProvider != null) {
            // Flushes the pending log lines, with a short wait to not delay the IDE shutdown
            loggerProvider.shutdown().join(2, TimeUnit.SECONDS);
        }
    }
}
