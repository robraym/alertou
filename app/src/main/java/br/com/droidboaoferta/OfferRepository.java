package br.com.droidboaoferta;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class OfferRepository {
    private static final String PREFS = "offer_preferences";
    private static final String KEY_OFFERS = "recent_offers";
    private static final String KEY_ARCHIVED_OFFERS = "archived_offers";
    private static final String KEY_TRASHED_OFFERS = "trashed_offers";
    private static final String KEY_PROCESSED_MESSAGES = "processed_messages";
    private static final int MAX_NON_PROPERTY_OFFERS = 30;
    private static final int MAX_STORED_OFFERS_PER_PRODUCT = 3;
    private static final int MAX_PROCESSED_MESSAGES = 500;

    private final Context context;
    private final SharedPreferences preferences;
    private final Runnable recentOfferSaved;

    OfferRepository(SharedPreferences preferences) {
        this(preferences, () -> { });
    }

    OfferRepository(SharedPreferences preferences, Runnable recentOfferSaved) {
        this.context = null;
        this.preferences = preferences;
        this.recentOfferSaved = recentOfferSaved;
    }

    OfferRepository(Context context) {
        this.context = context.getApplicationContext();
        preferences = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.recentOfferSaved = () -> this.context.sendBroadcast(
                new android.content.Intent(OfferMonitor.ACTION_OFFER_FOUND)
                        .setPackage(this.context.getPackageName()));
    }

    boolean markOfferProcessed(long chatId, long messageId, long interestId) {
        synchronized (OfferStorage.LOCK) {
            String key = chatId + ":" + messageId + ":" + interestId;
            List<String> processed = readProcessedMessages();
            if (processed.contains(key)) {
                return false;
            }
            processed.add(0, key);
            if (processed.size() > MAX_PROCESSED_MESSAGES) {
                processed = new ArrayList<>(processed.subList(0, MAX_PROCESSED_MESSAGES));
            }
            preferences.edit().putString(KEY_PROCESSED_MESSAGES, new JSONArray(processed).toString()).apply();
            return true;
        }
    }

    void add(ObservedOffer offer) {
        synchronized (OfferStorage.LOCK) {
            if (context != null && new OfferInvalidationRepository(context).isInvalidated(offer)) {
                return;
            }
            if (isTrashedProductOffer(offer)) return;
            List<ObservedOffer> offers = new ArrayList<>(getRecentForValidation());
            ObservedOffer newest = offer;
            for (ObservedOffer item : offers) {
                if (isSameStoredProduct(item, offer) && item.getObservedAt() > newest.getObservedAt()) {
                    newest = item;
                }
            }
            ObservedOffer selected = newest;
            offers.removeIf(item -> isSameStoredProduct(item, offer)
                    || isSameObservedOffer(item, offer));
            offers.add(0, selected);
            saveOffers(KEY_OFFERS, trimOffers(sortByObservedAt(offers)));
            long changedAt = System.currentTimeMillis();
            CloudSyncStore.rememberRecentChanged(context, changedAt);
        }
        // Publish each saved result before the caller notifies the user or continues its batch.
        recentOfferSaved.run();
    }

    void clearProcessedForInterest(long interestId) {
        synchronized (OfferStorage.LOCK) {
            List<String> processed = new ArrayList<>(readProcessedMessages());
            String suffix = ":" + interestId;
            processed.removeIf(item -> item.endsWith(suffix));
            preferences.edit().putString(KEY_PROCESSED_MESSAGES, new JSONArray(processed).toString()).apply();
        }
    }

    void clearRecentForInterest(long interestId) {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            boolean changed = recent.removeIf(offer -> offer.getInterestId() == interestId);
            if (changed) {
                saveOffers(KEY_OFFERS, recent);
                long changedAt = System.currentTimeMillis();
                CloudSyncStore.rememberRecentChanged(context, changedAt);
            }
        }
    }

    /** True when the current Alertou list already contains this exact property listing. */
    boolean containsRecentOffer(String id) {
        if (id == null || id.trim().isEmpty()) {
            return false;
        }
        synchronized (OfferStorage.LOCK) {
            for (ObservedOffer offer : readOffers(KEY_OFFERS)) {
                if (id.equals(offer.getId())) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Updates a store product's metadata without making an unchanged price look newly observed. */
    void refreshStoreProduct(ObservedOffer current) {
        synchronized (OfferStorage.LOCK) {
            if (context != null && new OfferInvalidationRepository(context).isInvalidated(current)) {
                return;
            }
            if (isTrashedProductOffer(current)) return;
            List<ObservedOffer> offers = new ArrayList<>(getRecentForValidation());
            ObservedOffer stored = null;
            for (ObservedOffer item : offers) {
                if (item.getId().equals(current.getId())) {
                    stored = item;
                    break;
                }
            }
            ObservedOffer refreshed = stored == null ? current : new ObservedOffer(
                    current.getId(), current.getInterestId(), current.getInterest(),
                    current.getSource(), current.getPrice(), current.getMaximumPrice(),
                    stored.getObservedAt(), current.getLink(), current.getTelegramPostLink(),
                    current.getProductTitle());
            List<ObservedOffer> updated = new ArrayList<>(offers);
            updated.removeIf(item -> isSameStoredProduct(item, current));
            updated.add(0, refreshed);
            updated = trimOffers(sortByObservedAt(updated));
            if (areSameOfferLists(offers, updated)) {
                return;
            }
            saveOffers(KEY_OFFERS, updated);
            CloudSyncStore.rememberRecentChanged(context, System.currentTimeMillis());
        }
    }

    /** Keeps one current lowest-price reference for each property alert. */
    void replacePropertyMarketReference(ObservedOffer offer) {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> offers = new ArrayList<>(getRecentForValidation());
            offers.removeIf(item -> PropertyMarketReferenceSettings.isReference(item)
                    && item.getInterestId() == offer.getInterestId());
            offers.add(0, offer);
            saveOffers(KEY_OFFERS, trimOffers(sortByObservedAt(offers)));
            CloudSyncStore.rememberRecentChanged(context, System.currentTimeMillis());
        }
    }

    ObservedOffer getPropertyMarketReference(long interestId) {
        synchronized (OfferStorage.LOCK) {
            for (ObservedOffer offer : getRecentForValidation()) {
                if (PropertyMarketReferenceSettings.isReference(offer)
                        && offer.getInterestId() == interestId) {
                    return offer;
                }
            }
            return null;
        }
    }

    void clearRecentForPropertyAlert(long interestId) {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            boolean changed = recent.removeIf(offer -> offer.getInterestId() == interestId
                    && !PropertyMarketReferenceSettings.isReference(offer));
            if (changed) {
                saveOffers(KEY_OFFERS, recent);
                CloudSyncStore.rememberRecentChanged(context, System.currentTimeMillis());
            }
        }
    }

    boolean clearRecentOffer(String id) {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            boolean changed = recent.removeIf(offer -> offer.getId().equals(id));
            if (changed) {
                saveOffers(KEY_OFFERS, recent);
                CloudSyncStore.rememberRecentChanged(context, System.currentTimeMillis());
            }
            return changed;
        }
    }


    boolean clearPropertyMarketReferences() {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            boolean changed = recent.removeIf(PropertyMarketReferenceSettings::isReference);
            if (changed) {
                saveOffers(KEY_OFFERS, recent);
                CloudSyncStore.rememberRecentChanged(context, System.currentTimeMillis());
            }
            return changed;
        }
    }

    boolean clearPropertyMarketReferences(long interestId) {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            boolean changed = recent.removeIf(offer ->
                    PropertyMarketReferenceSettings.isReference(offer)
                            && offer.getInterestId() == interestId);
            if (changed) {
                saveOffers(KEY_OFFERS, recent);
                CloudSyncStore.rememberRecentChanged(context, System.currentTimeMillis());
            }
            return changed;
        }
    }

    void reconcileRecentWithInterests(List<Interest> interests) {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            List<ObservedOffer> reconciled = new ArrayList<>();
            long now = System.currentTimeMillis();
            for (ObservedOffer offer : recent) {
                Interest matchingInterest = findMatchingInterest(offer, interests);
                boolean propertyMarketReference = PropertyMarketReferenceSettings.isReference(offer);
                if (matchingInterest == null
                        || !matchesInterestPriceLimit(offer, matchingInterest)
                        || (propertyMarketReference && !PropertyMarketReferenceSettings.isEnabled(context))
                        || (!propertyMarketReference && matchingInterest.isPrice()
                        && !OfferTextParser.isPlausiblePriceForInterest(
                        offer.getPrice(), matchingInterest.getTerm()))
                        || !OfferEligibility.canDisplay(offer, now)) {
                    continue;
                }
                reconciled.add(new ObservedOffer(
                        offer.getId(),
                        matchingInterest.getId(),
                        getReconciledInterestName(offer, matchingInterest),
                        offer.getSource(),
                        offer.getPrice(),
                        matchingInterest.getMaximumPrice(),
                        offer.getObservedAt(),
                        getReconciledOfferLink(offer, matchingInterest),
                        offer.getTelegramPostLink(),
                        offer.getProductTitle()));
            }
            reconciled = trimOffers(sortByObservedAt(keepNewestStoredProducts(reconciled)));
            if (areSameOfferLists(recent, reconciled)) {
                return;
            }
            saveOffers(KEY_OFFERS, reconciled);
            long changedAt = System.currentTimeMillis();
            CloudSyncStore.rememberRecentChanged(context, changedAt);
        }
    }

    static boolean matchesInterestPriceLimit(ObservedOffer offer, Interest interest) {
        return interest.isCoupon() ? offer.getPrice() >= interest.getMaximumPrice()
                : offer.getPrice() <= interest.getMaximumPrice();
    }

    /** Removes offers from sources retired in this version, including saved and archived lists. */
    void removeRetiredStoreOffers() {
        synchronized (OfferStorage.LOCK) {
            boolean changed = false;
            for (String key : new String[]{KEY_OFFERS, KEY_ARCHIVED_OFFERS, KEY_TRASHED_OFFERS}) {
                List<ObservedOffer> offers = new ArrayList<>(readOffers(key));
                if (offers.removeIf(offer -> offer.getId().startsWith("kabum_"))) {
                    saveOffers(key, offers);
                    changed = true;
                }
            }
            if (changed) {
                CloudSyncStore.rememberRecentChanged(context, System.currentTimeMillis());
            }
        }
    }

    private String getReconciledInterestName(ObservedOffer offer, Interest matchingInterest) {
        if (matchingInterest.isPrice()) {
            return matchingInterest.getTerm();
        }
        if (matchingInterest.isProperty()) {
            String propertyName = PropertyPageResult.normalizeCondominiumName(
                    matchingInterest.getPropertyName());
            return propertyName.isEmpty()
                    ? context.getString(R.string.property_interest_unknown_name)
                    : propertyName;
        }
        return offer.getInterest();
    }

    private String getReconciledOfferLink(ObservedOffer offer, Interest matchingInterest) {
        if (matchingInterest.isProperty()) {
            String normalizedUrl = PropertyPageClient.normalizeListingUrl(offer.getLink());
            if (normalizedUrl != null) {
                return normalizedUrl;
            }
            String listingUrl = PropertyPageClient.buildListingUrlFromOfferId(offer.getId());
            if (!listingUrl.isEmpty()) {
                return listingUrl;
            }
        }
        return offer.getLink();
    }

    private boolean areSameOfferLists(List<ObservedOffer> first, List<ObservedOffer> second) {
        if (first.size() != second.size()) {
            return false;
        }
        for (int index = 0; index < first.size(); index++) {
            if (!hasSameStoredValues(first.get(index), second.get(index))) {
                return false;
            }
        }
        return true;
    }

    private boolean hasSameStoredValues(ObservedOffer first, ObservedOffer second) {
        return first.getId().equals(second.getId())
                && first.getInterestId() == second.getInterestId()
                && first.getInterest().equals(second.getInterest())
                && first.getSource().equals(second.getSource())
                && Double.compare(first.getPrice(), second.getPrice()) == 0
                && Double.compare(first.getMaximumPrice(), second.getMaximumPrice()) == 0
                && first.getObservedAt() == second.getObservedAt()
                && first.getLink().equals(second.getLink())
                && first.getTelegramPostLink().equals(second.getTelegramPostLink())
                && first.getProductTitle().equals(second.getProductTitle());
    }

    void archive(String id) {
        synchronized (OfferStorage.LOCK) {
            if (moveOffer(id, KEY_OFFERS, KEY_ARCHIVED_OFFERS)) {
                long changedAt = System.currentTimeMillis();
                CloudSyncStore.rememberRecentChanged(context, changedAt);
                CloudSyncStore.rememberArchivedChanged(context, changedAt);
                CloudSyncStore.markLocalChanged(context);
            }
        }
    }

    void unarchive(String id) {
        synchronized (OfferStorage.LOCK) {
            if (moveOffer(id, KEY_ARCHIVED_OFFERS, KEY_OFFERS)) {
                long changedAt = System.currentTimeMillis();
                CloudSyncStore.rememberRecentChanged(context, changedAt);
                CloudSyncStore.rememberArchivedChanged(context, changedAt);
                CloudSyncStore.markLocalChanged(context);
            }
        }
    }

    void unarchiveAll() {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> archived = new ArrayList<>(readOffers(KEY_ARCHIVED_OFFERS));
            if (archived.isEmpty()) {
                return;
            }
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            for (ObservedOffer offer : archived) {
                recent.removeIf(item -> item.getId().equals(offer.getId()));
                recent.add(0, offer);
            }
            preferences.edit().putString(KEY_OFFERS, OfferStorage.encode(sortByObservedAt(recent)))
                    .putString(KEY_ARCHIVED_OFFERS, "[]").apply();
            long changedAt = System.currentTimeMillis();
            CloudSyncStore.rememberRecentChanged(context, changedAt);
            CloudSyncStore.rememberArchivedChanged(context, changedAt);
            CloudSyncStore.markLocalChanged(context);
        }
    }

    void unarchive(List<ObservedOffer> offers) {
        synchronized (OfferStorage.LOCK) {
            if (offers == null || offers.isEmpty()) {
                return;
            }
            Set<String> ids = new HashSet<>();
            for (ObservedOffer offer : offers) {
                ids.add(offer.getId());
            }
            List<ObservedOffer> archived = new ArrayList<>(readOffers(KEY_ARCHIVED_OFFERS));
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            boolean changed = false;
            for (ObservedOffer offer : archived) {
                if (!ids.contains(offer.getId())) {
                    continue;
                }
                recent.removeIf(item -> item.getId().equals(offer.getId()));
                recent.add(0, offer);
                changed = true;
            }
            if (!changed) {
                return;
            }
            archived.removeIf(offer -> ids.contains(offer.getId()));
            preferences.edit().putString(KEY_OFFERS, OfferStorage.encode(sortByObservedAt(recent)))
                    .putString(KEY_ARCHIVED_OFFERS, OfferStorage.encode(archived)).apply();
            long changedAt = System.currentTimeMillis();
            CloudSyncStore.rememberRecentChanged(context, changedAt);
            CloudSyncStore.rememberArchivedChanged(context, changedAt);
            CloudSyncStore.markLocalChanged(context);
        }
    }

    void trash(String id) {
        synchronized (OfferStorage.LOCK) {
            for (ObservedOffer offer : readOffers(KEY_OFFERS)) {
                if (offer.getId().equals(id)) {
                    trashDisplayedRecent(Collections.singletonList(offer));
                    return;
                }
            }
        }
    }

    boolean trashAllRecent() {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            if (recent.isEmpty()) {
                return false;
            }
            List<ObservedOffer> trashed = new ArrayList<>(readOffers(KEY_TRASHED_OFFERS));
            for (ObservedOffer offer : recent) {
                trashed.removeIf(item -> item.getId().equals(offer.getId()));
                trashed.add(0, offer);
            }
            preferences.edit().putString(KEY_OFFERS, "[]")
                    .putString(KEY_TRASHED_OFFERS, OfferStorage.encode(sortByObservedAt(trashed))).apply();
            long changedAt = System.currentTimeMillis();
            CloudSyncStore.rememberRecentChanged(context, changedAt);
            CloudSyncStore.rememberTrashChanged(context, changedAt);
            return true;
        }
    }

    boolean trashRecent(List<String> ids) {
        synchronized (OfferStorage.LOCK) {
            if (ids == null || ids.isEmpty()) {
                return false;
            }
            Set<String> targetIds = new HashSet<>(ids);
            List<ObservedOffer> targets = new ArrayList<>();
            for (ObservedOffer offer : readOffers(KEY_OFFERS)) {
                if (targetIds.contains(offer.getId())) targets.add(offer);
            }
            return trashDisplayedRecent(targets);
        }
    }

    /** Preserves the exact offers confirmed on screen, even if a concurrent update removed them. */
    boolean trashDisplayedRecent(List<ObservedOffer> displayed) {
        synchronized (OfferStorage.LOCK) {
            if (displayed == null || displayed.isEmpty()) return false;
            java.util.Map<String, ObservedOffer> targets = new java.util.LinkedHashMap<>();
            Set<String> selectedProducts = new HashSet<>();
            for (ObservedOffer offer : displayed) {
                targets.put(offer.getId(), offer);
                if (!isPropertyOffer(offer) && !offer.getId().startsWith("coupon|")) {
                    selectedProducts.add(normalize(offer.getInterest()));
                }
            }
            List<ObservedOffer> remaining = new ArrayList<>();
            Set<String> movedRecentIds = new HashSet<>();
            for (ObservedOffer offer : readOffers(KEY_OFFERS)) {
                boolean sameSelectedProduct = !isPropertyOffer(offer)
                        && !offer.getId().startsWith("coupon|")
                        && selectedProducts.contains(normalize(offer.getInterest()));
                if (targets.containsKey(offer.getId()) || sameSelectedProduct) {
                    // Prefer the latest stored version when the selected offer still exists.
                    targets.put(offer.getId(), offer);
                    movedRecentIds.add(offer.getId());
                } else remaining.add(offer);
            }
            List<ObservedOffer> trashed = new ArrayList<>(readOffers(KEY_TRASHED_OFFERS));
            boolean changed = !movedRecentIds.isEmpty();
            for (ObservedOffer offer : targets.values()) {
                boolean alreadyTrashed = trashed.stream().anyMatch(item -> item.getId().equals(offer.getId()));
                if (alreadyTrashed && !movedRecentIds.contains(offer.getId())) continue;
                trashed.removeIf(item -> item.getId().equals(offer.getId()));
                trashed.add(0, offer);
                changed = true;
            }
            if (!changed) return false;
            preferences.edit().putString(KEY_OFFERS, OfferStorage.encode(remaining))
                    .putString(KEY_TRASHED_OFFERS, OfferStorage.encode(sortByObservedAt(trashed))).apply();
            long changedAt = System.currentTimeMillis();
            CloudSyncStore.rememberRecentChanged(context, changedAt);
            CloudSyncStore.rememberTrashChanged(context, changedAt);
            return true;
        }
    }

    void trashArchived(String id) {
        synchronized (OfferStorage.LOCK) {
            if (moveOffer(id, KEY_ARCHIVED_OFFERS, KEY_TRASHED_OFFERS)) {
                long changedAt = System.currentTimeMillis();
                CloudSyncStore.rememberArchivedChanged(context, changedAt);
                CloudSyncStore.rememberTrashChanged(context, changedAt);
                CloudSyncStore.markLocalChanged(context);
            }
        }
    }

    void restoreTrashed(String id) {
        synchronized (OfferStorage.LOCK) {
            if (moveOffer(id, KEY_TRASHED_OFFERS, KEY_OFFERS)) {
                long changedAt = System.currentTimeMillis();
                CloudSyncStore.rememberRecentChanged(context, changedAt);
                CloudSyncStore.rememberTrashChanged(context, changedAt);
            }
        }
    }

    void restoreAllTrashed() {
        synchronized (OfferStorage.LOCK) {
            List<ObservedOffer> trashed = new ArrayList<>(readOffers(KEY_TRASHED_OFFERS));
            if (trashed.isEmpty()) {
                return;
            }
            List<ObservedOffer> recent = new ArrayList<>(readOffers(KEY_OFFERS));
            for (ObservedOffer offer : trashed) {
                recent.removeIf(item -> item.getId().equals(offer.getId()));
                recent.add(0, offer);
            }
            preferences.edit().putString(KEY_OFFERS, OfferStorage.encode(sortByObservedAt(recent)))
                    .putString(KEY_TRASHED_OFFERS, "[]").apply();
            long changedAt = System.currentTimeMillis();
            CloudSyncStore.rememberRecentChanged(context, changedAt);
            CloudSyncStore.rememberTrashChanged(context, changedAt);
        }
    }

    void deleteArchived(String id) {
        synchronized (OfferStorage.LOCK) {
            if (removeOffer(id, KEY_ARCHIVED_OFFERS)) {
                CloudSyncStore.rememberArchivedChanged(context, System.currentTimeMillis());
                CloudSyncStore.markLocalChanged(context);
            }
        }
    }

    void deleteTrashed(String id) {
        synchronized (OfferStorage.LOCK) {
            if (removeOffer(id, KEY_TRASHED_OFFERS)) {
                CloudSyncStore.rememberTrashChanged(context, System.currentTimeMillis());
            }
        }
    }

    void clearTrashed() {
        synchronized (OfferStorage.LOCK) {
            saveOffers(KEY_TRASHED_OFFERS, new ArrayList<>());
            CloudSyncStore.rememberTrashChanged(context, System.currentTimeMillis());
        }
    }

    void deleteTrashed(List<ObservedOffer> offers) {
        synchronized (OfferStorage.LOCK) {
            if (offers == null || offers.isEmpty()) {
                return;
            }
            Set<String> ids = new HashSet<>();
            for (ObservedOffer offer : offers) {
                ids.add(offer.getId());
            }
            List<ObservedOffer> trashed = new ArrayList<>(readOffers(KEY_TRASHED_OFFERS));
            if (!trashed.removeIf(offer -> ids.contains(offer.getId()))) {
                return;
            }
            saveOffers(KEY_TRASHED_OFFERS, trashed);
            CloudSyncStore.rememberTrashChanged(context, System.currentTimeMillis());
        }
    }

    List<ObservedOffer> getRecent() {
        List<ObservedOffer> recent = keepNewestStoredProducts(new ArrayList<>(readOffers(KEY_OFFERS)));
        OfferLinkValidationStore validation = new OfferLinkValidationStore(context);
        long now = System.currentTimeMillis();
        recent.removeIf(offer -> !OfferEligibility.canDisplay(offer, now) || !validation.canDisplay(offer));
        return keepOffersPerProduct(recent, ProductNotificationLimiter.MAX_PER_PRODUCT);
    }

    List<ObservedOffer> getRecentForValidation() {
        List<ObservedOffer> recent = keepNewestStoredProducts(new ArrayList<>(readOffers(KEY_OFFERS)));
        long now = System.currentTimeMillis();
        recent.removeIf(offer -> !OfferEligibility.canDisplay(offer, now));
        // Preserve the existing three candidates while saving and validating new offers.
        return keepOffersPerProduct(recent, MAX_STORED_OFFERS_PER_PRODUCT);
    }

    /** Chooses the lowest priced offers across stores and Telegram for each product. */
    List<ObservedOffer> keepOffersPerProduct(List<ObservedOffer> offers, int limit) {
        List<ObservedOffer> retained = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        List<ObservedOffer> ordered = new ArrayList<>(offers);
        ordered.sort(Comparator.comparingDouble(ObservedOffer::getPrice)
                .thenComparing(Comparator.comparingLong(ObservedOffer::getObservedAt).reversed()));
        for (ObservedOffer offer : ordered) {
            if (isPropertyOffer(offer) || offer.getId().startsWith("coupon|")) {
                retained.add(offer);
                continue;
            }
            String product = normalize(offer.getInterest());
            int count = counts.containsKey(product) ? counts.get(product) : 0;
            if (count >= limit) continue;
            counts.put(product, count + 1);
            retained.add(offer);
        }
        return sortByObservedAt(retained);
    }

    List<ObservedOffer> getArchived() {
        return readOffers(KEY_ARCHIVED_OFFERS);
    }

    List<ObservedOffer> getTrashed() {
        return readOffers(KEY_TRASHED_OFFERS);
    }

    private boolean moveOffer(String id, String fromKey, String toKey) {
        List<ObservedOffer> from = new ArrayList<>(readOffers(fromKey));
        ObservedOffer target = null;
        for (ObservedOffer offer : from) {
            if (offer.getId().equals(id)) {
                target = offer;
                break;
            }
        }
        if (target == null) {
            return false;
        }
        from.removeIf(offer -> offer.getId().equals(id));
        List<ObservedOffer> to = new ArrayList<>(readOffers(toKey));
        to.removeIf(offer -> offer.getId().equals(id));
        to.add(0, target);
        preferences.edit().putString(fromKey, OfferStorage.encode(from))
                .putString(toKey, OfferStorage.encode(sortByObservedAt(to))).apply();
        return true;
    }

    private boolean removeOffer(String id, String key) {
        List<ObservedOffer> offers = new ArrayList<>(readOffers(key));
        boolean removed = offers.removeIf(offer -> offer.getId().equals(id));
        if (!removed) {
            return false;
        }
        saveOffers(key, offers);
        return true;
    }

    private List<ObservedOffer> trimOffers(List<ObservedOffer> offers) {
        List<ObservedOffer> sorted = sortByObservedAt(offers);
        List<ObservedOffer> retained = new ArrayList<>();
        int nonPropertyOffers = 0;
        for (ObservedOffer offer : sorted) {
            // Imóveis são limitados pelos filtros de cada alerta (e, no caso de CEP,
            // pelo máximo escolhido pelo usuário). Um teto global faria uma rua apagar
            // a outra da tela, por isso nunca os descartamos aqui.
            if (isPropertyOffer(offer) || nonPropertyOffers < MAX_NON_PROPERTY_OFFERS) {
                retained.add(offer);
                if (!isPropertyOffer(offer)) {
                    nonPropertyOffers++;
                }
            }
        }
        return retained;
    }

    private boolean isPropertyOffer(ObservedOffer offer) {
        if (offer == null) return false;
        String id = offer.getId();
        return id.startsWith("property|") || PropertyMarketReferenceSettings.isReference(offer);
    }

    private boolean isTrashedProductOffer(ObservedOffer offer) {
        if (isPropertyOffer(offer) || offer.getId().startsWith("coupon|")) return false;
        for (ObservedOffer trashed : readOffers(KEY_TRASHED_OFFERS)) {
            if (trashed.getId().equals(offer.getId())) return true;
        }
        return false;
    }

    private List<ObservedOffer> sortByObservedAt(List<ObservedOffer> offers) {
        offers.sort(Comparator.comparingLong(ObservedOffer::getObservedAt).reversed());
        return offers;
    }

    private void saveOffers(String key, List<ObservedOffer> offers) {
        preferences.edit().putString(key, OfferStorage.encode(offers)).apply();
    }

    private List<ObservedOffer> readOffers(String key) {
        return OfferStorage.read(preferences, key);
    }

    private Interest findMatchingInterest(ObservedOffer offer, List<Interest> interests) {
        for (Interest interest : interests) {
            if (offer.getInterestId() != 0L && offer.getInterestId() == interest.getId()) {
                return interest;
            }
        }
        String normalizedOfferTerm = OfferTextParser.normalize(offer.getInterest());
        for (Interest interest : interests) {
            if (normalizedOfferTerm.equals(OfferTextParser.normalize(interest.getTerm()))) {
                return interest;
            }
        }
        return null;
    }

    private boolean isSameObservedOffer(ObservedOffer first, ObservedOffer second) {
        return first.getInterestId() == second.getInterestId()
                && normalize(first.getInterest()).equals(normalize(second.getInterest()))
                && normalize(first.getSource()).equals(normalize(second.getSource()))
                && Double.compare(first.getPrice(), second.getPrice()) == 0
                && first.getObservedAt() == second.getObservedAt()
                && first.getLink().equals(second.getLink());
    }

    private boolean isSameStoredProduct(ObservedOffer first, ObservedOffer second) {
        if (first.getId().equals(second.getId())) {
            return true;
        }
        if (!normalize(first.getInterest()).equals(normalize(second.getInterest()))) {
            return false;
        }
        if (!normalize(first.getSource()).equals(normalize(second.getSource()))) return false;
        String firstTitle = normalize(first.getProductTitle());
        String secondTitle = normalize(second.getProductTitle());
        String firstLink = normalizeLink(first.getLink());
        String secondLink = normalizeLink(second.getLink());
        if (firstLink.isEmpty() || !firstLink.equals(secondLink)) {
            return false;
        }
        if (!firstTitle.isEmpty() && !secondTitle.isEmpty()) {
            return firstTitle.equals(secondTitle);
        }
        // Registros gravados por versões antigas não possuíam o título real do produto.
        // Link e preço iguais são a única identidade segura disponível para a migração.
        return Double.compare(first.getPrice(), second.getPrice()) == 0;
    }

    private List<ObservedOffer> keepNewestStoredProducts(List<ObservedOffer> offers) {
        List<ObservedOffer> newest = new ArrayList<>();
        for (ObservedOffer candidate : sortByObservedAt(new ArrayList<>(offers))) {
            boolean alreadyKept = false;
            for (ObservedOffer kept : newest) {
                if (isSameStoredProduct(kept, candidate)) {
                    alreadyKept = true;
                    break;
                }
            }
            if (!alreadyKept) {
                newest.add(candidate);
            }
        }
        return newest;
    }

    private String normalizeLink(String value) {
        String normalized = normalize(value);
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private List<String> readProcessedMessages() {
        List<String> processed = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(preferences.getString(KEY_PROCESSED_MESSAGES, "[]"));
            for (int index = 0; index < array.length(); index++) {
                processed.add(array.getString(index));
            }
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
        return processed;
    }
}
