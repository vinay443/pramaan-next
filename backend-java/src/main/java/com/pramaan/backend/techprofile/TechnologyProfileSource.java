package com.pramaan.backend.techprofile;

import com.pramaan.backend.techprofile.TechModels.ObservedProfile;
import java.util.Optional;

/**
 * Where the OBSERVED technology profile of an application comes from. One implementation exists today,
 * {@link MockTechnologyProfileSource} (source TECH_PROFILE_MOCK, scenario file). This is the extension point for the
 * future CMDB feed: implement this interface against the CMDB and make it the primary bean; drift detection,
 * impact assessment and re-onboarding do not change.
 */
public interface TechnologyProfileSource {

    /** Source label stored on drift events, e.g. TECH_PROFILE_MOCK. */
    String sourceSystem();

    /** Empty when the source has nothing for this application + environment. */
    Optional<ObservedProfile> observe(String applicationSlug, String environment);
}
