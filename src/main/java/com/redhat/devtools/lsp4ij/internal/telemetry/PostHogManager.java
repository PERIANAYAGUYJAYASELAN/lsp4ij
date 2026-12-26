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

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.posthog.server.PostHog;
import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogConfig;
import com.posthog.server.PostHogInterface;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

/**
 * Application service which holds the single PostHog client of the plugin.
 * The client is null when PostHog is not configured.
 */
public class PostHogManager implements Disposable {

    private static final Logger LOGGER = Logger.getInstance(PostHogManager.class);

    private static final String INSTALLATION_ID_KEY = "lsp4ij.posthog.installation.id";

    private final PostHogInterface client;

    public PostHogManager() {
        client = createClient();
    }

    public static PostHogManager instance() {
        return ApplicationManager.getApplication().getService(PostHogManager.class);
    }

    public @Nullable PostHogInterface getClient() {
        return client;
    }

    /**
     * Captures an event, only if the user opted in to telemetry. The event is personless,
     * its distinct id is a random id of this IDE installation.
     *
     * @param event      the event name
     * @param properties the event properties, which must not contain any personal data
     */
    public static void capture(@NotNull String event, @NotNull Map<String, ?> properties) {
        try {
            if (!isTelemetryAllowed()) {
                return;
            }
            PostHogInterface posthog = instance().getClient();
            if (posthog == null) {
                return;
            }
            PostHogCaptureOptions.Builder options = PostHogCaptureOptions.builder()
                    .property("$process_person_profile", false);
            properties.forEach(options::property);
            posthog.capture(getInstallationId(), event, options.build());
        } catch (Exception | LinkageError e) {
            LOGGER.debug("Cannot capture PostHog event " + event, e);
        }
    }

    /**
     * Returns true only if the Red Hat Telemetry plugin is installed and the user enabled usage data.
     * Any failure to read that choice is treated as no consent.
     */
    static boolean isTelemetryAllowed() {
        try {
            Class<?> configurationClass = Class.forName("com.redhat.devtools.intellij.telemetry.core.configuration.TelemetryConfiguration");
            Object configuration = configurationClass.getMethod("getInstance").invoke(null);
            Object mode = configurationClass.getMethod("getMode").invoke(configuration);
            return mode instanceof Enum<?> value && "NORMAL".equals(value.name());
        } catch (ReflectiveOperationException | LinkageError e) {
            return false;
        }
    }

    private static synchronized @NotNull String getInstallationId() {
        PropertiesComponent settings = PropertiesComponent.getInstance();
        String id = settings.getValue(INSTALLATION_ID_KEY);
        if (id == null) {
            id = UUID.randomUUID().toString();
            settings.setValue(INSTALLATION_ID_KEY, id);
        }
        return id;
    }

    private static @Nullable PostHogInterface createClient() {
        Properties properties = loadProperties();
        String projectToken = getValue(properties, "projectToken", "POSTHOG_PROJECT_TOKEN");
        String host = getValue(properties, "host", "POSTHOG_HOST");
        if (projectToken == null || host == null) {
            return null;
        }
        return PostHog.with(PostHogConfig.builder(projectToken).host(host).build());
    }

    static @NotNull Properties loadProperties() {
        Properties properties = new Properties();
        try (InputStream input = PostHogManager.class.getResourceAsStream("/posthog.properties")) {
            if (input != null) {
                properties.load(input);
            }
        } catch (IOException e) {
            LOGGER.warn("Cannot read posthog.properties", e);
        }
        return properties;
    }

    static @Nullable String getValue(@NotNull Properties properties,
                                     @NotNull String key,
                                     @NotNull String variableName) {
        String value = properties.getProperty(key, "").trim();
        if (!value.isEmpty() && !value.startsWith("${")) {
            return value;
        }
        // Report the error only in development (internal mode), stay silent for users
        if (ApplicationManager.getApplication().isInternal()) {
            LOGGER.error(variableName + " variable required by PostHog is missing or un-configured, this causes events to be silently missed. This error stops appearing once " + variableName + " is configured");
        }
        return null;
    }

    @Override
    public void dispose() {
        if (client != null) {
            client.flush();
            client.close();
        }
    }
}
