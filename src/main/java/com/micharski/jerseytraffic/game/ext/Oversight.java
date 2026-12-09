package com.micharski.jerseytraffic.game.ext;

import com.micharski.jerseytraffic.game.Revision;

/**
 * Extension point: an observer of everything entered in the revision table. The MVP does
 * nothing with it. Reprimands from the Commissioner would be implemented here.
 */
@FunctionalInterface
public interface Oversight {

    void onRevision(Revision revision);

    Oversight NONE = revision -> { };
}
