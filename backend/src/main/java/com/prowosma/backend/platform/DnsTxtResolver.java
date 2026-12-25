package com.prowosma.backend.platform;

import java.util.List;

/** Looks up the TXT records of a DNS name. A separate interface so tests can answer without the network. */
public interface DnsTxtResolver {
    /** Empty when the name has no TXT records or the lookup fails. */
    List<String> txt(String name);
}
