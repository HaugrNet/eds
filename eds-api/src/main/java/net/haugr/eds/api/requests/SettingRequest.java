/*
 * EDS, Encrypted Data Share - open source Cryptographic Sharing system.
 * Copyright (c) 2016-2026, haugr.net
 * mailto: eds AT haugr DOT net
 *
 * EDS is free software; you can redistribute it and/or modify it under the
 * terms of the Apache License, as published by the Apache Software Foundation.
 *
 * EDS is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the Apache License for more details.
 *
 * You should have received a copy of the Apache License, version 2, along with
 * this program; If not, you can download a copy of the License
 * here: https://www.apache.org/licenses/
 */
package net.haugr.eds.api.requests;

import org.eclipse.microprofile.openapi.annotations.media.Schema;
import jakarta.json.bind.annotation.JsonbNillable;
import net.haugr.eds.api.common.Constants;
import jakarta.json.bind.annotation.JsonbProperty;
import jakarta.json.bind.annotation.JsonbPropertyOrder;
import java.util.HashMap;
import java.util.Map;

/**
 * <p>This request Object may only be used by the Stone Administrator to alter
 * settings, or add/delete custom settings. Standard settings cannot be deleted.
 * With an empty map, every administrator reads the settings.</p>
 *
 * <p>An omitted, null or empty Settings map requests a read.</p>
 *
 * <p>Please see {@link Authentication} for information about the account and
 * credentials information.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@JsonbPropertyOrder(Constants.FIELD_SETTINGS)
@Schema(description = "Request to read or change settings. An empty map only reads them (every administrator); a map with settings changes them (Stone Administrator only).")
public final class SettingRequest extends Authentication {

    /** The Map of Settings. */
    @Schema(nullable = true, description = "Settings to write, as key-value pairs: a request with a map is a write of every key in it, judged against the settings as the database stores them, "
            + "not as the stone remembers them. A value equal to the stored one changes nothing; an empty value deletes a custom setting, and one which is not there changes nothing; "
            + "standard settings can't be deleted. Without the map the settings are only read.")
    @JsonbProperty(value = Constants.FIELD_SETTINGS)
    @JsonbNillable
    private HashMap<String, String> settings = HashMap.newHashMap(0);

    // =========================================================================
    // Standard Methods (Constructor, Setters & Getters)
    // =========================================================================

    /**
     * Default Constructor.
     */
    public SettingRequest() {
        // Generating JavaDoc requires an explicit Constructor, SonarQube
        // requires explicit comment in empty methods, hence this comment
        // for the default, empty, constructor.
    }

    /**
     * Set the Map of Settings.
     *
     * @param settings Map of Settings
     */
    public void setSettings(final Map<String, String> settings) {
        this.settings = (settings == null) ? new HashMap<>() : new HashMap<>(settings);
    }

    /**
     * Retrieves the Map of Settings.
     *
     * @return Map of Settings
     */
    public Map<String, String> getSettings() {
        return new HashMap<>(settings);
    }
}
