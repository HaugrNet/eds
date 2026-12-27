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

import jakarta.json.bind.annotation.JsonbNillable;
import jakarta.json.bind.annotation.JsonbProperty;
import jakarta.json.bind.annotation.JsonbPropertyOrder;
import java.io.Serial;
import java.util.Map;
import net.haugr.eds.api.common.Constants;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * <p>The request which declares a feature with the credentials in its body
 * (FEATURES.md): the way to replace a declaration when the stone asks for the
 * passphrase of the Stone Administrator, as {@link FeatureRequest} comes with
 * a Session only.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@JsonbPropertyOrder({
        Constants.FIELD_FEATURE,
        Constants.FIELD_DECLARATION })
@Schema(description = "Request to add a feature or replace its declaration, with the credentials in the body.")
public final class DeclareFeatureRequest extends Authentication {

    /** {@link Constants#SERIAL_VERSION_UID}. */
    @Serial
    private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;

    /** The name of the feature. */
    @Schema(description = "The name of the feature, the one in its declaration.", maxLength = Constants.MAX_FEATURE_NAME_LENGTH, examples = { "calendar" })
    @JsonbProperty(value = Constants.FIELD_FEATURE)
    @JsonbNillable
    private String feature = null;

    /** The declaration of the feature. */
    @Schema(description = "The declaration: a JSON object as text, see the Features operations for its form.", maxLength = Constants.MAX_DECLARATION_LENGTH)
    @JsonbProperty(value = Constants.FIELD_DECLARATION)
    @JsonbNillable
    private String declaration = null;

    // =========================================================================
    // Standard Methods (Constructor, Setters & Getters)
    // =========================================================================

    /**
     * Default Constructor.
     */
    public DeclareFeatureRequest() {
        // Generating JavaDoc requires an explicit Constructor, SonarQube
        // requires explicit comment in empty methods, hence this comment
        // for the default, empty, constructor.
    }

    /**
     * Sets the name of the feature.
     *
     * @param feature The name of the feature
     */
    public void setFeature(final String feature) {
        this.feature = feature;
    }

    /**
     * Retrieves the name of the feature.
     *
     * @return The name of the feature
     */
    public String getFeature() {
        return feature;
    }

    /**
     * Sets the declaration of the feature.
     *
     * @param declaration The declaration of the feature
     */
    public void setDeclaration(final String declaration) {
        this.declaration = declaration;
    }

    /**
     * Retrieves the declaration of the feature.
     *
     * @return The declaration of the feature
     */
    public String getDeclaration() {
        return declaration;
    }

    // =========================================================================
    // Standard Methods
    // =========================================================================

    /**
     * {@inheritDoc}
     *
     * <p>The declaration is checked by the stone, which says what is wrong with it.</p>
     */
    @Override
    public Map<String, String> validate() {
        final Map<String, String> errors = super.validate();

        checkNotNullEmptyOrTooLong(errors, Constants.FIELD_FEATURE, feature, Constants.MAX_FEATURE_NAME_LENGTH, "The name of the feature is missing or too long.");

        return errors;
    }
}
