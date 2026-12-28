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
package net.haugr.eds.core.managers;

import net.haugr.eds.core.jce.SecretEDSKey;

/**
 * <p>What a download token holds (DATA.md, "The download token"): the Member and
 * the Session it was made with, by their IDs; the content it was made for, by the
 * version of the Circle Secret and the ETag; and the key which opens that one
 * content. Not the Session token, and no key of the Member.</p>
 *
 * @param sessionId The row of the Session which the token was made with
 * @param memberId  External ID of the Member
 * @param keyId     The key row of the Circle Secret the content was encrypted with
 * @param etag      Quoted ETag of the content
 * @param objectKey The object key, which opens that one content
 * @author Kim Jensen
 * @since EDS 2.0
 */
public record DownloadGrant(long sessionId, String memberId, long keyId, String etag, SecretEDSKey objectKey) {
}
