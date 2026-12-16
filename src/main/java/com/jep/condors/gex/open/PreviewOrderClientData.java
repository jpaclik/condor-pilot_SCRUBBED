package com.jep.condors.gex.open;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class PreviewOrderClientData {
	private long entryCandidateSnapshotId;
	private String symbol;
	private String expirationDate;
	private float maxDelta;
	private int numberContracts;
	private boolean limitOrder;
	private String limitPrice;
	private String pricingProfile;
	private String putStrikes;
	private String callStrikes;
	/** "Put debit" / "Call debit" for directional debit verticals; "Put spread"/"Call spread"/etc. otherwise. */
	private String positionType;
	/** Open position id — used by /gex-close-debit to close an existing debit. */
	private int positionId;
}
