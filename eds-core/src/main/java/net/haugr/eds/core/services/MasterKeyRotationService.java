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
package net.haugr.eds.core.services;

import jakarta.inject.Inject;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.ManagementBean;
import net.haugr.eds.core.model.Settings;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * <p>The replacement of the MasterKey (RUNTIME.md, "Replacing the MasterKey"):
 * the Stone Administrator starts it, and it runs in the background.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Path(Constants.REST_MASTERKEY_ROTATION)
@Tag(name = "Master Key", description = "Operations for managing the system master key.")
public class MasterKeyRotationService {

    private final ManagementBean managementBean;
    private final Settings settings;

    public MasterKeyRotationService() {
        this(null);
    }

    @Inject
    public MasterKeyRotationService(final ManagementBean managementBean) {
        this.managementBean = managementBean;
        this.settings = Settings.getInstance();
    }

    @Operation(
            summary = "Replace the master key",
            description = "Starts the replacement of the MasterKey by the one which every stone has beside the current "
                    + "one: it was given at the start (EDS_MASTERKEY_NEXT_URL), or with the MasterKey request "
                    + "(nextSecret). The request is refused unless "
                    + "this stone has it, and it has the strength of a MasterKey and "
                    + "is not the current one, and unless no other replacement runs. Every value which is sealed under the MasterKey and every seal of a "
                    + "row is then sealed anew in the background, in batches which can be resumed; when nothing is left, the new MasterKey takes over, "
                    + "all Sessions end, and the invitations which were not yet accepted end. A whole backup of the database from before still "
                    + "opens with the old source.")
    @APIResponse(responseCode = "200", description = "The outcome of the request; see returnCode.",
            content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = MasterKeyRotationResponse.class)))
    @POST
    @Consumes(CommonService.CONSUMES)
    @Produces(CommonService.PRODUCES)
    public Response rotate(@NotNull final MasterKeyRotationRequest request) {
        return CommonService.runRequest(settings, () -> managementBean.masterKeyRotation(request), Constants.REST_MASTERKEY_ROTATION);
    }
}
