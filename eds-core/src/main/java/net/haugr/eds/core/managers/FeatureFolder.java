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

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.FeatureDao;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;

/**
 * <p>Rules for the folders of the features of a Circle (FEATURES.md), which hold
 * the entries: Data Objects of the type {@code entry}. Folder and entries
 * are written by the feature only, so the rules of its declaration hold; the
 * data requests may read them, but not add, change, move, copy or delete
 * them. While a feature is switched off in a Circle, they can't read them
 * either, and neither an entry which is past its age (<code>keep: age</code>):
 * it is not found, as it is not on the feature's own requests.</p>
 *
 * <p>The name of a feature's folder, a dot and the name of a feature, can't
 * clash with a name of a Data Object: a data request which gives a name
 * starting with a dot is refused as a whole (ProcessDataRequest).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class FeatureFolder {

    /** Message of the refusals. */
    public static final String RESERVED = "The folder of a feature and its entries are written by the feature only.";

    private FeatureFolder() {
        // Utility class, no instances.
    }

    /**
     * True if the Metadata is an entry of a feature.
     *
     * @param metadata Metadata
     * @return True for an entry
     */
    public static boolean isEntry(final MetadataEntity metadata) {
        return (metadata != null) && Objects.equals(Constants.ENTRY_TYPENAME, metadata.getType().getName());
    }

    /**
     * True if the Metadata is the folder of a feature of its Circle.
     *
     * @param dao      DAO, to look the feature up
     * @param metadata Metadata
     * @return True for the folder of a feature
     */
    public static boolean isFeatureFolder(final DataDao dao, final MetadataEntity metadata) {
        return (metadata != null)
                && isNamedAsFeatureFolder(metadata)
                && (features(dao).findCircleFeatureByFolder(metadata.getId()) != null);
    }

    /**
     * True if the Metadata belongs to a feature: its folder or an entry.
     *
     * @param dao      DAO, to look the feature up
     * @param metadata Metadata
     * @return True if written by the feature only
     */
    public static boolean isFeature(final DataDao dao, final MetadataEntity metadata) {
        return isEntry(metadata) || isFeatureFolder(dao, metadata);
    }

    /**
     * True if the Metadata belongs to a feature which is switched off in its
     * Circle, so nothing of it is read.
     *
     * @param dao      DAO, to look the feature up
     * @param metadata Metadata
     * @return True if hidden
     */
    public static boolean isSwitchedOff(final DataDao dao, final MetadataEntity metadata) {
        if (metadata == null) {
            return false;
        }
        CircleFeatureEntity feature = null;
        if (isEntry(metadata)) {
            feature = features(dao).findCircleFeatureByFolder(metadata.getParentId());
        } else if (isNamedAsFeatureFolder(metadata)) {
            feature = features(dao).findCircleFeatureByFolder(metadata.getId());
        }

        return (feature != null) && (feature.getState() == FeatureState.OFF);
    }

    /**
     * True if the Metadata is an entry which is past its age: its kind is kept
     * up to an age and it is added before that, so the feature's own requests
     * don't show it either.
     *
     * @param dao      DAO, to look the entry up
     * @param metadata Metadata
     * @return True if expired
     */
    public static boolean isExpired(final DataDao dao, final MetadataEntity metadata) {
        if (!isEntry(metadata)) {
            return false;
        }
        final EntryEntity entry = features(dao).findEntryByMetadata(metadata);
        if (entry == null) {
            return false;
        }
        final LocalDateTime cutoff = FeatureManager.expiry(entry.getCircleFeature()).get(entry.getKind());

        return (cutoff != null) && entry.getAdded().isBefore(cutoff);
    }

    /**
     * True if the data requests don't read the Metadata: it belongs to a
     * feature which is switched off, or it is an entry past its age.
     *
     * @param dao      DAO, to look the feature up
     * @param metadata Metadata
     * @return True if it is as if it weren't there
     */
    public static boolean isHidden(final DataDao dao, final MetadataEntity metadata) {
        return isSwitchedOff(dao, metadata) || isExpired(dao, metadata);
    }

    /**
     * As {@link #isHidden}, but as the feature is now, not as it was when the
     * request read it before: it may have been switched on or off, or have been
     * told to keep its entries for another time.
     *
     * @param dao      DAO, to look the feature up
     * @param metadata Metadata
     * @return True if it is as if it weren't there
     */
    public static boolean isHiddenNow(final DataDao dao, final MetadataEntity metadata) {
        if (isEntry(metadata)) {
            features(dao).forgetFeatureOf(metadata, metadata.getParentId());
        } else if (isNamedAsFeatureFolder(metadata)) {
            features(dao).forgetFeatureOf(metadata, metadata.getId());
        }

        return isHidden(dao, metadata);
    }

    /** A folder whose name starts with a dot: only such a one can be the folder of a feature. */
    private static boolean isNamedAsFeatureFolder(final MetadataEntity metadata) {
        return Objects.equals(Constants.FOLDER_TYPENAME, metadata.getType().getName()) && (metadata.getName() != null) && metadata.getName().startsWith(".");
    }

    /**
     * What a listing of a folder leaves out: for the folder of a feature, for
     * each kind kept up to an age, the time before which its entries are
     * expired; empty for any other folder.
     *
     * @param dao    DAO, to look the feature up
     * @param folder The folder
     * @return The cutoffs of the kinds, empty if none apply
     */
    public static Map<String, LocalDateTime> expiryOfFolder(final DataDao dao, final MetadataEntity folder) {
        final CircleFeatureEntity feature = isFeatureFolder(dao, folder) ? features(dao).findCircleFeatureByFolder(folder.getId()) : null;

        return (feature != null) ? FeatureManager.expiry(feature) : Map.of();
    }

    /**
     * Refuses a data request which would write a feature's folder or entry.
     *
     * @param refused True to refuse
     */
    public static void refuseIf(final boolean refused) {
        AbstractManager.throwConditionalException(refused, ReturnCode.ILLEGAL_ACTION, RESERVED);
    }

    private static FeatureDao features(final DataDao dao) {
        return (dao instanceof FeatureDao feature) ? feature : new FeatureDao(dao.entityManager());
    }
}
