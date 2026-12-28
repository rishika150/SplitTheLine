package splittheline.core.scanner;

import splittheline.core.GrantChain;
import splittheline.core.Receipt;

/** A grant this device has accepted, and the receipt it gave. */
public record IncomingTransfer(GrantChain chain, Receipt receipt) {}
