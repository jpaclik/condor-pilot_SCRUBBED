package com.jep.condors.data.ordertxs;

import static com.jep.condors.data.ordertxs.LegSignatureUtil.sigFrom;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.jep.condors.analytics.outcome.PositionOutcomeRecorder;
import com.jep.condors.analytics.snapshot.EntryCandidateSnapshotRepository;
import com.jep.condors.analytics.snapshot.PositionEntrySnapshotRecorder;
import com.jep.condors.analytics.snapshot.PositionGexSnapshotEntity;
import com.jep.condors.analytics.snapshot.PositionTechSnapshotEntity;
import com.jep.condors.data.ordertxs.LegSignatureUtil.LegSig;
import com.jep.condors.service.EntityIdsService;
import com.jep.tw.shared.data.tasty.transactions.TastyTransactionItem;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * ArrangePositions: groups and applies Tastytrade transactions to per-symbol positions.
 *
 * <p><b>Summary</b>:
 * This service takes a list of {@code TastyTransactionItem} for a single underlying symbol,
 * groups them by {@code orderId}, and for each order constructs an {@code OrderTxsGroup}
 * which derives:
 * <ul>
 *   <li>orderType — OPEN, CLOSE, ROLL_DATES, ROLL_STRIKES</li>
 *   <li>strategy — verticalSpread, ironCondor, callOption, putOption</li>
 *   <li>legs summary, expiration date CSV, and net order price (credit/debit)</li>
 * </ul>
 * Using that, it finds or creates an {@code OrderTxsContainer} inside the current
 * {@code SymbolPositions}, appends an {@code OrderTxTableRow}, updates status (Open/Closed),
 * increments {@code numberRolls} on roll orders, and advances {@code maxOrderId}.
 *
 * <p><b>Notes</b>:
 * <ul>
 *   <li><b>Persistence rule</b>: only multi-leg spreads are persisted —
 *       {@code verticalSpread} and {@code ironCondor}. Single-leg {@code callOption} and
 *       {@code putOption} orders are <em>skipped</em> for persistence. We still advance
 *       {@code maxOrderId} so they are not reprocessed.</li>
 *   <li>Container selection prefers matching expiration date sets among OPEN containers,
 *       then any overlap, and finally the most recent OPEN as a fallback.</li>
 *   <li>Sorting of orders is chronological by {@code orderId} to preserve sequence.</li>
 * </ul>
 */

@Service
@RequiredArgsConstructor
@Slf4j
public class ArrangePositions {
	
	private final EntityIdsService entityIdsService;
	private final EntryCandidateSnapshotRepository entryCandidateSnapshotRepository;
	private final PositionEntrySnapshotRecorder positionEntrySnapshotRecorder;
	private final PositionOutcomeRecorder positionOutcomeRecorder;
	
	public boolean processTastyTxItems( List<TastyTransactionItem> txItems, SymbolPositions currentSymbolPositions) {

	    if (txItems == null || txItems.isEmpty() || currentSymbolPositions == null) {
	        return false;
	    }

	    final String symbol = currentSymbolPositions.getSymbol();
	    if (symbol == null || symbol.isBlank()) {
	        return false;
	    }

	    // --- Synthesize "Buy to Close" items for Receive Deliver / Assignment transactions.
	    //     These arrive with orderId=null and would otherwise be dropped, leaving the short
	    //     leg stuck in the open-sig set and the container permanently "Open".
	    //     Negative synthetic orderId avoids inflating maxOrderId.
	    List<TastyTransactionItem> synthesized = synthesizeAssignmentBtc(txItems, symbol);
	    if (!synthesized.isEmpty()) {
	        List<TastyTransactionItem> augmented = new ArrayList<>(txItems);
	        augmented.addAll(synthesized);
	        txItems = augmented;
	    }

	    // --- Filter to this symbol and group by orderId ---
	    Map<Long, List<TastyTransactionItem>> byOrder =
	    	    txItems.stream()
	    	        .filter(t -> t != null
	    	            && t.getUnderlyingSymbol() != null
	    	            && !t.getUnderlyingSymbol().isBlank()
	    	            && symbol.equalsIgnoreCase(t.getUnderlyingSymbol().trim()))
	    	        .filter(t -> t.getOrderId() != null) 
	    	        .collect(Collectors.groupingBy(
	    	            TastyTransactionItem::getOrderId));

	    if (byOrder.isEmpty()) {
	        return false;
	    }
	    
	    long dropped = txItems.stream()
	    	    .filter(Objects::nonNull)
	    	    .filter(t -> symbol.equalsIgnoreCase(String.valueOf(t.getUnderlyingSymbol()).trim()))
	    	    .filter(t -> t.getOrderId() == null)
	    	    .count();
	    log.debug("Dropped {} items with null orderId for symbol {}", dropped, symbol);	    

	    // --- Gather existing orderIds to detect "new" orders quickly ---
	    Set<Long> existingOrderIds = new HashSet<>();
	    if (currentSymbolPositions.getPositionContainers() != null) {
	        for (OrderTxsContainer c : currentSymbolPositions.getPositionContainers()) {
	            if (c != null && c.getOrderTxTableRows() != null) {
	                for (OrderTxTableRow r : c.getOrderTxTableRows()) {
	                	if ( r != null )  {
	                    	existingOrderIds.add(r.getOrderId());
	                    }
	                }
	            }
	        }
	    }

	    long persistedMax = currentSymbolPositions.getMaxOrderId();

	    // Only consider orderIds that are definitely new:
	    //  (a) strictly greater than persisted maxOrderId  OR
	    //  (b) not seen among existingOrderIds (covers late/out-of-order arrivals)
	    List<Long> newOrderIds = byOrder.keySet().stream()
	            .filter(oid -> oid != null)
	            .filter(oid -> (oid > persistedMax) || !existingOrderIds.contains(oid))
	            .sorted() // ensure chronological processing
	            .collect(Collectors.toList());

	    if (newOrderIds.isEmpty()) {
	        return false; // no mutations to persist
	    }

	    boolean mutated = false;
	    if (currentSymbolPositions.getPositionContainers() == null) {
	        currentSymbolPositions.setPositionContainers(new ArrayList<>());
	    }

	    for (Long oid : newOrderIds) {
	        List<TastyTransactionItem> legs = byOrder.get(oid);
	        if (legs == null || legs.isEmpty()) continue;

	        // Build a group helper; it determines order type, prices, legs summary, exp date(s), etc.
	        OrderTxsGroup group =  new OrderTxsGroup(legs);
	        
            // Skip single-leg option orders; we only persist spreads (vertical/iron condor).
            // Exception: assignment-synthesized BTC items are single-leg closes that must be
            // processed so the short leg is removed from open sigs.
            OrderTxsGroup.Strategy strat = group.getStrategy();
            if (strat == OrderTxsGroup.Strategy.callOption || strat == OrderTxsGroup.Strategy.putOption) {
                boolean isAssignment = legs.stream()
                        .anyMatch(t -> "Assignment".equals(t.getTransactionSubType()));
                if (!isAssignment) {
                    if (oid > currentSymbolPositions.getMaxOrderId()) {
                        currentSymbolPositions.setMaxOrderId(oid);
                        mutated = true;
                    }
                    log.trace("Skipping non-spread option order ({}), symbol={}, orderId={}", strat, symbol, oid);
                    continue;
                }
                log.info("ASSIGNMENT_CLOSE processing single-leg BTC symbol={} orderId={}", symbol, oid);
            }

            // Be explicit and ensure derived fields are available
            group.setLegsSummary(group.buildLegsSummaryForTable()); // <-- capture the summary
	        //float orderPrice = group.getOrderPrice();
	        String expCsv = safeString(group.getExpDateCsv()); // e.g. "9/19/25" or "9/19/25,10/17/25"
	        OrderTxsGroup.OrderType type = group.getOrderType();

	        // Find the appropriate container (existing open one by matching expiry, else last open, else new)
	        OrderTxsContainer container = selectTargetContainer(currentSymbolPositions, expCsv, type, legs);

	        if (container == null && type != OrderTxsGroup.OrderType.open) {
	            // Do not create a new position unless the first/earliest order is OPEN.
	            if (oid > currentSymbolPositions.getMaxOrderId()) {
	                currentSymbolPositions.setMaxOrderId(oid); // avoid reprocessing later
	                mutated = true;
	            }
	            log.debug("Skipping new container for non-OPEN first order: symbol={}, orderId={}, type={}", symbol, oid, type);
	            continue;
	        }
	        
	        // Create new position if needed
	        if (container == null) {
	            container = new OrderTxsContainer();

	            Long existingPositionId = entryCandidateSnapshotRepository
	                    .findByOpenOrderId(oid)
	                    .map(s -> s.getPositionId())
	                    .orElse(null);

	            long positionId = (existingPositionId != null)
	                    ? existingPositionId.longValue()
	                    : entityIdsService.generateNextId("position_item_group");

	            container.setUserId(currentSymbolPositions.getUserId());
	            container.setPositionId((int) positionId);
	            container.setSymbol(symbol);
	            container.setStatus("Open");
	            container.setExpDates(expCsv);
	            currentSymbolPositions.getPositionContainers().add(container);
	        }
	        
			long positionId = container.getPositionId();

			if (type == OrderTxsGroup.OrderType.open) {

			    entryCandidateSnapshotRepository
			        .findByOpenOrderId(oid)
			        .ifPresentOrElse(snapshot -> {

			            if (snapshot.getPositionId() == null) {
			            	snapshot.setOpenOrderId(oid);
			                snapshot.setPositionId(positionId);
			                snapshot.setOpenedAt( Instant.now());
			                entryCandidateSnapshotRepository.save(snapshot);
			            }

			            PositionTechSnapshotEntity tech = PositionTechSnapshotEntity.from(snapshot);
			            PositionGexSnapshotEntity gex  = PositionGexSnapshotEntity.from(snapshot);

			            positionEntrySnapshotRecorder.recordOnOpen(positionId, tech, gex);
			            
			            log.info(
			            	    "ENTRY_LINKED symbol={} orderId={} positionId={} source={}",
			            	    symbol,
			            	    oid,
			            	    positionId,
			            	    snapshot.getCandidateSource()
			            	);
			            
			        }, () -> {
			            log.warn("No EntryCandidateSnapshot found for OPEN orderId={} (symbol={}, positionId={})",
			                    oid, symbol, positionId);
			        });
			}

	        // If this is a roll that moves dates, keep container.expDates in sync with the group's CSV
	        if (type == OrderTxsGroup.OrderType.roll_dates) {
	            container.setExpDates(expCsv);
	        } else if ((container.getExpDates() == null || container.getExpDates().isBlank()) && !expCsv.isBlank()) {
	            // Initialize expDates for brand-new containers or if not yet set
	            container.setExpDates(expCsv);
	        }

	        // Build and attach the table row
	        OrderTxTableRow row = OrderTxTableRow.buildFromOrderTxsGroup(oid, group);
	        row.setTastyTxItems(legs);           // persist the raw Tasty legs
	        container.addOrderTransaction(row);  // maintains totalProfit
	        
	        // Always recompute actual open legs after applying this order
	        Set<LegSig> openNow = computeCurrentlyOpenSigs(container);	        

	        // Update rolls counter, nothing else
	        if (type == OrderTxsGroup.OrderType.roll_dates
	                || type == OrderTxsGroup.OrderType.roll_strikes) {
	            container.setNumberRolls(container.getNumberRolls() + 1);
	        }	  
	        
	        String prevStatus = container.getStatus();
	        boolean wasOpen = !"Closed".equalsIgnoreCase(prevStatus);

	        // Set status from truth on the ground
	        boolean nowClosed = openNow.isEmpty();
	        container.setStatus(nowClosed ? "Closed" : "Open");

	        // 🔑 Record outcome ONLY on transition Open → Closed
	        if (wasOpen && nowClosed) {
	            positionOutcomeRecorder.recordClosedPosition(container);
	        }

	        // Track max order id seen for this symbol
	        if (oid > currentSymbolPositions.getMaxOrderId()) {
	            currentSymbolPositions.setMaxOrderId(oid);
	        }

	        mutated = true;
	    }

	    return mutated;
	}

	// ---------- helpers (keep private and small) ----------

	private static String safeString(String s) {
	    return (s == null) ? "" : s.trim();
	}

	private static Set<String> expSet(String csv) {
	    if (csv == null || csv.isBlank()) return Collections.emptySet();
	    Set<String> set = new HashSet<>();
	    for (String p : csv.split(",")) {
	        String t = p.trim();
	        if (!t.isEmpty()) set.add(t);
	    }
	    return set;
	}
	
	/**
	 * Choose the most plausible container to receive this order:
	 *  1) exact (set-wise) match on expDates among OPEN containers
	 *  2) overlap on any expiration among OPEN containers
	 *  3) most-recent OPEN container
	 *  4) none -> caller will create a new container
	 */
	private static OrderTxsContainer selectTargetContainer(
	        SymbolPositions s,
	        String expCsv,
	        OrderTxsGroup.OrderType type,
	        List<TastyTransactionItem> incomingLegs) {

	    List<OrderTxsContainer> open = (s.getPositionContainers() == null)
	            ? new ArrayList<>()
	            : s.getPositionContainers().stream()
	                .filter(c -> c != null && !"Closed".equalsIgnoreCase(c.getStatus()))
	                .collect(Collectors.toList());

	    Set<String> groupDates = expSet(expCsv);

	    // Candidates among OPEN containers: exact date match first, then overlap
	    List<OrderTxsContainer> openCandidates = new ArrayList<>();
	    for (OrderTxsContainer c : open) {
	        if (groupDates.equals(expSet(c.getExpDates()))) openCandidates.add(c);
	    }
	    if (openCandidates.isEmpty()) {
	        for (OrderTxsContainer c : open) {
	            Set<String> cd = expSet(c.getExpDates());
	            for (String d : groupDates) { if (cd.contains(d)) { openCandidates.add(c); break; } }
	        }
	    }

	    // For OPEN orders: attach only if dates matched; otherwise force new container
	    if (type == OrderTxsGroup.OrderType.open) {
	        return openCandidates.isEmpty() ? null : openCandidates.get(0);
	    }

	    // For CLOSE/ROLL: require strikes of closing legs to exist in the container's currently-open set
	    for (OrderTxsContainer c : openCandidates) {
	        if (closersMatchKnownOpenStrikes(c, incomingLegs)) return c;
	    }

	    // No OPEN container matched; try ANY container by dates (handles partial close → roll on a previously closed container)
	    List<OrderTxsContainer> all = (s.getPositionContainers() == null)
	            ? new ArrayList<>()
	            : s.getPositionContainers();

	    List<OrderTxsContainer> allCandidates = new ArrayList<>();
	    for (OrderTxsContainer c : all) {
	        if (groupDates.equals(expSet(c.getExpDates()))) allCandidates.add(c);
	    }
	    if (allCandidates.isEmpty()) {
	        for (OrderTxsContainer c : all) {
	            Set<String> cd = expSet(c.getExpDates());
	            for (String d : groupDates) { if (cd.contains(d)) { allCandidates.add(c); break; } }
	        }
	    }

	    for (OrderTxsContainer c : allCandidates) {
	        if (closersMatchKnownOpenStrikes(c, incomingLegs)) return c;
	    }

	    // No strike/date match – refuse to attach
	    return null;
	}
	
	private static boolean closersMatchKnownOpenStrikes(OrderTxsContainer c, List<TastyTransactionItem> incomingLegs) {
	    // Build the set of closing leg signatures from the incoming order
	    Set<LegSig> closing = incomingLegs == null ? Collections.emptySet()
	            : incomingLegs.stream()
	                .filter(t -> t != null && t.getAction() != null && t.getAction().toLowerCase().contains("to close"))
	                .map(LegSignatureUtil::sigFrom)
	                .filter(Objects::nonNull)
	                .collect(Collectors.toSet());

	    if (closing.isEmpty()) {
	        // If we can’t identify closers, fall back to prior behavior (date-only) for safety
	        return true;
	    }

	    // Compute container’s currently-open strikes by walking its rows in orderId sequence
	    Set<LegSig> openNow = computeCurrentlyOpenSigs(c);

	    // ✅ Allow attach if at least one closing leg matches a currently-open leg
	    for (LegSig sig : closing) {
	        if (openNow.contains(sig)) return true;
	    }
	    return false;
	}

	/**
	 * For each "Receive Deliver / Assignment" transaction (which has a null orderId and would
	 * otherwise be silently dropped), creates a synthetic "Buy to Close" TastyTransactionItem
	 * that the normal orderId-based processing path can handle.
	 *
	 * Uses a negative orderId (-transactionId) so it never inflates maxOrderId.
	 */
	private static List<TastyTransactionItem> synthesizeAssignmentBtc(
	        List<TastyTransactionItem> txItems,
	        String symbol) {

	    List<TastyTransactionItem> result = new ArrayList<>();

	    for (TastyTransactionItem t : txItems) {
	        if (t == null) continue;
	        if (t.getOrderId() != null) continue;
	        if (!"Receive Deliver".equals(t.getTransactionType())) continue;
	        if (!"Assignment".equals(t.getTransactionSubType())) continue;
	        if (t.getSymbol() == null || t.getId() == null) continue;
	        if (!symbol.equalsIgnoreCase(t.getUnderlyingSymbol() != null ? t.getUnderlyingSymbol().trim() : "")) continue;

	        // Skip old assignments that can never match an open container — they would
	        // retry on every sync indefinitely since the synthetic orderId is never persisted.
	        if (isOccExpiredBeyond(t.getSymbol(), 20)) {
	            log.trace("ASSIGNMENT_SKIP_EXPIRED symbol={} occSymbol={}", symbol, t.getSymbol());
	            continue;
	        }

	        TastyTransactionItem synth = new TastyTransactionItem();
	        synth.setSymbol(t.getSymbol());
	        synth.setUnderlyingSymbol(t.getUnderlyingSymbol());
	        synth.setQuantity(t.getQuantity());
	        synth.setExecutedAt(t.getExecutedAt());
	        synth.setTransactionDate(t.getTransactionDate());
	        synth.setDescription(t.getDescription());
	        synth.setAction("Buy to Close");
	        synth.setOrderId(-t.getId()); // negative to avoid inflating maxOrderId
	        synth.setTransactionType("Receive Deliver");
	        synth.setTransactionSubType("Assignment");

	        log.info("ASSIGNMENT_SYNTHESIZED symbol={} occSymbol={} synthOrderId={}",
	                symbol, t.getSymbol(), synth.getOrderId());

	        result.add(synth);
	    }

	    return result;
	}

	/**
	 * Returns true if the OCC-encoded option symbol carries an expiry date that is
	 * more than {@code days} days in the past. Used to suppress synthesis for old
	 * assignments that can never match an open container.
	 *
	 * OCC format: <underlying><YYMMDD><C|P><strike×1000 zero-padded to 8 digits>
	 * The last 15 characters always contain the date+type+strike suffix.
	 */
	private static boolean isOccExpiredBeyond(String occSymbol, int days) {
	    if (occSymbol == null) return false;
	    try {
	        String trimmed = occSymbol.trim();
	        if (trimmed.length() < 15) return false;
	        String tail = trimmed.substring(trimmed.length() - 15);
	        int yy = Integer.parseInt(tail.substring(0, 2)) + 2000;
	        int mm = Integer.parseInt(tail.substring(2, 4));
	        int dd = Integer.parseInt(tail.substring(4, 6));
	        return LocalDate.of(yy, mm, dd).isBefore(LocalDate.now().minusDays(days));
	    } catch (Exception e) {
	        return false;
	    }
	}

	private static Set<LegSig> computeCurrentlyOpenSigs(OrderTxsContainer c) {
	    Set<LegSig> open = new HashSet<>();
	    if (c == null || c.getOrderTxTableRows() == null) return open;

	    // Process rows in chronological order
	    var rows = new ArrayList<>(c.getOrderTxTableRows());
	    rows.sort(Comparator.comparing(OrderTxTableRow::getOrderId, Comparator.nullsLast(Long::compare)));

	    for (OrderTxTableRow r : rows) {
	        if (r == null || r.getTastyTxItems() == null) continue;
	        for (TastyTransactionItem t : r.getTastyTxItems()) {
	            if (t == null || t.getAction() == null) continue;
	            LegSig sig = sigFrom(t);
	            if (sig == null) continue;

	            String a = t.getAction().toLowerCase();
	            if (a.contains("to open")) {
	                open.add(sig);
	            } else if (a.contains("to close")) {
	                open.remove(sig);
	            }
	        }
	    }
	    return open;
	}
}
