package splittheline.core.scanner;

import java.util.Optional;
import splittheline.core.GrantChain;
import splittheline.core.Receipt;

/** A grant this device has issued, and its receipt if one has arrived. */
public record OutgoingTransfer(GrantChain chain, Optional<Receipt> receipt) {}
