package splittheline.core.scanner;

import java.util.Optional;
import splittheline.core.FinalHead;
import splittheline.core.SignedManifest;

/** The one event that a store belongs to, and which of its devices this is. */
public record Enrollment(
        SignedManifest manifest, int device, Phase phase, Optional<FinalHead> finalHead) {}
