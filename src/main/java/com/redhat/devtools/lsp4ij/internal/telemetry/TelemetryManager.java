/*******************************************************************************
 * Copyright (c) 2023 Red Hat Inc. and others.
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
import com.redhat.devtools.lsp4ij.LanguageServersRegistry;
import com.redhat.devtools.lsp4ij.launching.templates.LanguageServerTemplate;
import com.redhat.devtools.lsp4ij.launching.templates.LanguageServerTemplateManager;
import com.redhat.devtools.lsp4ij.server.definition.LanguageServerDefinition;
import com.redhat.devtools.lsp4ij.server.definition.LanguageServerDefinitionListener;
import com.redhat.devtools.lsp4ij.server.definition.extension.ExtensionLanguageServerDefinition;
import com.redhat.devtools.lsp4ij.server.definition.launching.UserDefinedLanguageServerDefinition;
import com.redhat.devtools.lsp4ij.telemetry.TelemetryEventName;
import com.redhat.devtools.lsp4ij.telemetry.TelemetryService;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Helper to initialize Telemetry. A Telemetry service based on <a href="https://github.com/redhat-developer/intellij-redhat-telemetry">intellij-redhat-telemetry</a>,
 * will be instantiated if that plugin is installed, a No-Op Telemetry stub will be used otherwise.
 */
public class TelemetryManager implements Disposable {

    private TelemetryService telemetryService;
    private LanguageServerDefinitionListener telemetryListener;

    public TelemetryManager() {
        try {
            Class.forName("com.redhat.devtools.intellij.telemetry.core.service.TelemetryService");
            telemetryService = new RedHatTelemetryService();
        } catch (Exception ignore) {
            telemetryService = new NoOpTelemetryService();
        }
    }

    public static TelemetryManager instance() {
        return ApplicationManager.getApplication().getService(TelemetryManager.class);
    }

    /**
     * Initializes Telemetry by:
     * <ul>
     *     <li>registering a LanguageServerDefinitionListener to the LanguageServersRegistry,
     *         to report telemetry events for added/removed LanguageServerDefinition.
     *     </li>
     * </ul>
     */
    public synchronized void initialize() {
        if (telemetryListener != null) {
            return;
        }
        telemetryListener = createListener();
        LanguageServersRegistry.getInstance().addLanguageServerDefinitionListener(telemetryListener);
    }

    /**
     * Creates a LanguageServerDefinitionListener that will report telemetry events for added/removed LanguageServerDefinition
     */
    private LanguageServerDefinitionListener createListener() {

        return new LanguageServerDefinitionListener() {

            @Override
            public void handleAdded(@NotNull LanguageServerAddedEvent event) {
                // Send "lsp.server.added" telemetry event
                event.serverDefinitions.forEach(sd -> send(TelemetryEventName.LSP_SERVER_ADDED, sd));
            }

            @Override
            public void handleRemoved(@NotNull LanguageServerRemovedEvent event) {
                // Send "lsp.server.removed" telemetry event
                event.serverDefinitions.forEach(sd -> send(TelemetryEventName.LSP_SERVER_REMOVED, sd));
            }

            @Override
            public void handleChanged(@NotNull LanguageServerChangedEvent event) {
            }

            private void send(TelemetryEventName event, LanguageServerDefinition lsDef) {
                Map<String, String> eventProperties = getServerProperties(lsDef);
                if (eventProperties == null) {
                    return;
                }
                getTelemetryService().send(event, eventProperties);
                PostHogManager.capture(event.getEventName(), eventProperties);
            }
        };
    }

    /**
     * Returns the anonymized telemetry properties of a language server, or null if it must not be reported.
     */
    public static @Nullable Map<String, String> getServerProperties(@NotNull LanguageServerDefinition lsDef) {
        Map<String, String> properties = new HashMap<>(2);
        if (lsDef instanceof UserDefinedLanguageServerDefinition) {
            properties.put("user_defined", "true");
            properties.put("ls_label", getTemplateNames().contains(lsDef.getDisplayName()) ? lsDef.getDisplayName() : "User Custom LS");
        } else if (lsDef instanceof ExtensionLanguageServerDefinition) {
            properties.put("user_defined", "false");
            properties.put("ls_label", lsDef.getDisplayName());
        } else {
            return null;
        }
        return properties;
    }

    /**
     * Captures a PostHog event about a language server.
     */
    public static void captureServerEvent(@NotNull String event,
                                          @NotNull LanguageServerDefinition lsDef,
                                          @NotNull Map<String, String> extraProperties) {
        Map<String, String> properties = getServerProperties(lsDef);
        if (properties != null) {
            properties.putAll(extraProperties);
            PostHogManager.capture(event, properties);
        }
    }

    public TelemetryService getTelemetryService() {
        return telemetryService;
    }

    private static List<String> getTemplateNames() {
        return LanguageServerTemplateManager.getInstance().getTemplates().stream().map(LanguageServerTemplate::getName).toList();
    }

    @Override
    public void dispose() {
        if (telemetryListener != null) {
            LanguageServersRegistry.getInstance().removeLanguageServerDefinitionListener(telemetryListener);
        }
    }
}
