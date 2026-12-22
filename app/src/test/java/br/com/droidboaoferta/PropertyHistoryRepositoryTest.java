package br.com.droidboaoferta;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PropertyHistoryRepositoryTest {
    @Test public void removesLegacyAlternationAndKeepsNewConfirmedReadings() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));
        for (int i = 0; i < 8; i++) repository.recordMarketListingCount(1, 9 + i % 2, 1 + i * 120000L);
        PropertyMarketListingCountHistory history = repository.getMarketListingCountHistory(1);
        assertTrue(history.getPoints().isEmpty());
        assertEquals(0, history.getSuspiciousCount());
        assertTrue(history.getChartPoints().isEmpty());
        assertTrue(stored.get("market_listing_counts").contains("\"points\":[]"));
        repository.recordConfirmedMarketListingCount(1, 10, 2_000_000);
        history = repository.getMarketListingCountHistory(1);
        assertEquals(1, history.getPoints().size());
        assertEquals(0, history.getSuspiciousCount());
        assertEquals(1, history.getChartPoints().size());
        assertEquals(2_000_000L, history.getChartPoints().get(0).getObservedAt());
        assertTrue(history.getChartPoints().get(0).isConfirmed());
    }

    @Test public void leavesNormalChangesAndConfirmedAlternationIntact() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));
        repository.recordMarketListingCount(1, 10, 1);
        repository.recordMarketListingCount(1, 9, 3600001);
        repository.recordMarketListingCount(1, 10, 7200001);
        assertEquals(0, repository.getMarketListingCountHistory(1).getSuspiciousCount());
        for (int i = 0; i < 8; i++) repository.recordConfirmedMarketListingCount(2, 9 + i % 2, 1 + i * 120000L);
        assertEquals(0, repository.getMarketListingCountHistory(2).getSuspiciousCount());
    }

    @Test public void removesShortLegacyReturnWithoutWaitingForSixAlternations() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));
        repository.recordMarketListingCount(7, 59, 1);
        repository.recordMarketListingCount(7, 58, 120001);
        repository.recordMarketListingCount(7, 59, 240001);
        PropertyMarketListingCountHistory history = repository.getMarketListingCountHistory(7);
        assertEquals(2, history.getPoints().size());
        assertEquals(59, history.getPoints().get(0).getCount());
        assertEquals(59, history.getPoints().get(1).getCount());
        assertFalse(stored.get("market_listing_counts").contains("\"count\":58"));
    }

    @Test public void cleansActualGoPortugalSequenceWithOneFastReturnAndKeepsConfirmedBaseline() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));
        long[] timestamps = {1795031078093L, 1795065695585L, 1795070095099L,
                1795088847755L, 1795088893838L, 1795101887480L, 1795109035752L};
        for (int i = 0; i < timestamps.length; i++) {
            repository.recordMarketListingCount(7, i % 2 == 0 ? 61 : 60, timestamps[i]);
        }
        repository.recordConfirmedMarketListingCount(7, 61, 1795182977878L);
        PropertyMarketListingCountHistory history = repository.getMarketListingCountHistory(7);
        assertEquals(1, history.getPoints().size());
        assertEquals(61, history.getLatestCount());
        assertEquals(1795182977878L, history.getPoints().get(0).getObservedAt());
        assertTrue(history.getPoints().get(0).isConfirmed());
        assertFalse(stored.get("market_listing_counts").contains("\"count\":60"));
        assertEquals(1, repository.getMarketListingCountHistory(7).getPoints().size());
    }

    @Test public void keepsFastChangeThatHasNotReturnedToTheEarlierCount() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));
        repository.recordMarketListingCount(7, 59, 1);
        repository.recordMarketListingCount(7, 58, 120001);
        repository.recordMarketListingCount(7, 57, 240001);
        assertEquals(3, repository.getMarketListingCountHistory(7).getPoints().size());
    }
    @Test
    public void removesOnlyTheLegacyFirstPageLimitWhenAnOfficialHigherTotalExists() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));

        repository.recordMarketListingCount(1L, 20, 1L);
        repository.recordMarketListingCount(1L, 50, 2L);

        PropertyMarketListingCountHistory history = repository.getMarketListingCountHistory(1L);
        assertEquals(1, history.getPoints().size());
        assertEquals(50, history.getLatestCount());
    }

    @Test
    public void removesAnIsolatedEmptyListingCountBetweenMatchingReadings() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));

        repository.recordMarketListingCount(1L, 4, 1L);
        repository.recordMarketListingCount(1L, 0, 2L);
        repository.recordMarketListingCount(1L, 4, 3L);

        PropertyMarketListingCountHistory history = repository.getMarketListingCountHistory(1L);
        assertEquals(2, history.getPoints().size());
        assertEquals(4, history.getPoints().get(0).getCount());
        assertEquals(4, history.getLatestCount());
    }

    @Test
    public void hidesTotalProducedByRetiredUnavailableSubtractionRule() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        stored.put("market_listing_counts", "[{\"interest_id\":1,\"source_version\":3,"
                + "\"points\":[{\"observed_at\":1,\"count\":1}]}]");

        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));

        assertTrue(repository.getMarketListingCountHistory(1L).getPoints().isEmpty());
    }

    @Test
    public void flagsAnEmptyOrLargeUnexpectedDropForConfirmation() {
        assertTrue(PropertyHistoryRepository.isSuspiciousCountDrop(4, 0));
        assertTrue(PropertyHistoryRepository.isSuspiciousCountDrop(10, 4));
        assertFalse(PropertyHistoryRepository.isSuspiciousCountDrop(4, 3));
        assertFalse(PropertyHistoryRepository.isSuspiciousCountDrop(4, 4));
    }

    @Test
    public void reusesOnlyAnUnchangedIndividuallyVerifiedListing() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));
        PropertyPageListing listing = new PropertyPageListing("895590942", 27d, 399000d,
                "Go Portugal", "https://www.quintoandar.com.br/imovel/895590942/comprar");

        assertFalse(repository.hasVerifiedUnchangedListing(1L, listing));
        repository.recordObservation(1L, listing, 1L,
                PropertyListingMetadata.verified("895590942", 399000d, 27d, 0L, 0L));

        assertTrue(repository.hasVerifiedUnchangedListing(1L, listing));
        assertFalse(repository.hasVerifiedUnchangedListing(1L,
                listing.withSalePrice(398000d)));
        assertFalse(repository.hasVerifiedUnchangedListing(1L,
                new PropertyPageListing("895590942", 28d, 399000d, "Go Portugal",
                        listing.getUrl())));
    }

    @Test
    public void keepsWorkingLegacyHistoryIncludingGoPortugalDrop() throws Exception {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        JSONObject original = workingLegacyEntry();
        String originalJson = new org.json.JSONArray().put(original).toString();
        stored.put("entries", originalJson);
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));
        PropertyHistoryEntry history = repository.getForOffer(goPortugalOffer());
        assertEquals(15000d, history.getPriceDropAmount(), 0d);
        assertEquals(3.623d, history.getPriceDropPercentage(), 0.001d);
        assertEquals(100L, history.getFirstPublicationAt());
        assertEquals(originalJson, stored.get("entries"));
    }

    @Test
    public void restoresGoPortugalAlreadyValidatedAfterBroadMigrationWithoutDuplicatingPoints() throws Exception {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        JSONObject migrated = broadlyMigratedEntry();
        migrated.put("validation_status", "available").put("points", new org.json.JSONArray()
                .put(new JSONObject().put("observed_at", 3).put("price", 399000).put("area", 27)));
        stored.put("entries", new org.json.JSONArray().put(migrated).toString());
        android.content.SharedPreferences prefs = memoryPreferences(stored);
        PropertyHistoryEntry restored = new PropertyHistoryRepository(prefs).getForOffer(goPortugalOffer());
        assertEquals(2, restored.getPoints().size());
        assertEquals(15000d, restored.getPriceDropAmount(), 0d);
        assertEquals(100L, restored.getFirstPublicationAt());
        assertFalse(restored.hasUnverifiedHistory());
        assertEquals(2, new PropertyHistoryRepository(prefs).getForOffer(goPortugalOffer()).getPoints().size());
        assertTrue(new org.json.JSONArray(stored.get("entries")).getJSONObject(0).has("legacy_unverified"));
    }

    @Test
    public void restoresPendingMigrationOnlyWithCompatibleVerifiedListing() throws Exception {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        stored.put("entries", new org.json.JSONArray().put(broadlyMigratedEntry()).toString());
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));
        PropertyPageListing listing = new PropertyPageListing("895590942", 27, 399000, "", goPortugalOffer().getLink());
        repository.recordObservation(1, listing, 3, PropertyListingMetadata.empty());
        assertTrue(repository.getForOffer(goPortugalOffer()).getPoints().isEmpty());
        repository.recordObservation(1, listing, 4,
                PropertyListingMetadata.verified("895590942", 399000, 27, 0, 0));
        PropertyHistoryEntry restored = repository.getForOffer(goPortugalOffer());
        assertEquals(2, restored.getPoints().size());
        assertEquals(15000d, restored.getPriceDropAmount(), 0d);
        assertFalse(restored.isPendingValidation());
    }

    @Test
    public void keepsHistoryWhenSamePropertyMovesToAnotherAlert() throws Exception {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        stored.put("entries", new org.json.JSONArray().put(workingLegacyEntry()).toString());
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(stored));
        String url = goPortugalOffer().getLink();
        PropertyPageListing increased = new PropertyPageListing("895590942", 27, 450000,
                "Go Portugal", url);
        PropertyListingMetadata metadata = PropertyListingMetadata.verified(
                "895590942", 450000, 27, 0, 0);

        repository.recordObservation(2, increased, 3, metadata);
        ObservedOffer newAlertOffer = new ObservedOffer("property|2|895590942", 2,
                "Go Portugal", "QuintoAndar", 450000, 450000, 3, url, "");
        PropertyHistoryEntry history = repository.getForOffer(newAlertOffer);

        assertEquals(3, history.getPoints().size());
        assertEquals(414000d, history.getPoints().get(0).getPrice(), 0d);
        assertEquals(399000d, history.getPoints().get(1).getPrice(), 0d);
        assertEquals(450000d, history.getPoints().get(2).getPrice(), 0d);
        assertEquals(51000d, history.getLatestPriceChangeAmount(), 0d);
        assertEquals(12.781d, history.getLatestPriceChangePercentage(), 0.001d);
        assertEquals(0d, history.getPriceDropAmount(), 0d);
    }

    @Test
    public void doesNotRestoreMismatchedOrKnownUnavailableLegacyHistory() throws Exception {
        JSONObject migrated = broadlyMigratedEntry();
        assertFalse(PropertyHistoryRepository.restoreCompatibleLegacyHistory(migrated,
                PropertyListingMetadata.verified("other", 399000, 27, 0, 0)));
        assertFalse(PropertyHistoryRepository.restoreCompatibleLegacyHistory(migrated,
                PropertyListingMetadata.verified("895590942", 320000, 53, 0, 0)));
        migrated.put("validation_status", "unavailable");
        assertTrue(PropertyHistoryRepository.restoreCompatibleLegacyHistory(migrated, null));
        migrated.put("validation_status", "available");
        assertFalse(PropertyHistoryRepository.restoreCompatibleLegacyHistory(migrated,
                PropertyListingMetadata.verified("895590942", 399000, 27, 0, 0)));
        assertEquals(0, migrated.getJSONArray("points").length());
    }

    private static ObservedOffer goPortugalOffer() {
        return new ObservedOffer("property|1|895590942", 1, "Go Portugal", "QuintoAndar", 399000,
                415000, 2, PropertyPageClient.buildListingUrl("895590942"), "");
    }

    private static JSONObject workingLegacyEntry() throws Exception {
        return new JSONObject().put("interest_id", 1).put("listing_id", "895590942")
                .put("url", goPortugalOffer().getLink()).put("first_publication_at", 100L)
                .put("points", new org.json.JSONArray()
                        .put(new JSONObject().put("observed_at", 1).put("price", 414000).put("area", 27))
                        .put(new JSONObject().put("observed_at", 2).put("price", 399000).put("area", 27)));
    }

    private static JSONObject broadlyMigratedEntry() throws Exception {
        JSONObject original = workingLegacyEntry();
        return new JSONObject(original.toString()).put("legacy_unverified", original)
                .put("points", new org.json.JSONArray()).put("first_publication_at", 0)
                .put("identity_validation_version", 1).put("validation_status", "pending");
    }

    @Test
    public void isolatesOldHistoryOnlyAfterUnavailabilityIsConfirmed() throws Exception {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        String url = PropertyPageClient.buildListingUrl("118413857", true);
        JSONObject old = new JSONObject().put("interest_id", 1).put("listing_id", "118413857")
                .put("url", url).put("points", new org.json.JSONArray()
                        .put(new JSONObject().put("price", 520000).put("area", 40).put("observed_at", 1))
                        .put(new JSONObject().put("price", 320000).put("area", 40).put("observed_at", 2)));
        stored.put("entries", new org.json.JSONArray().put(old).toString());
        android.content.SharedPreferences prefs = memoryPreferences(stored);
        PropertyHistoryRepository repository = new PropertyHistoryRepository(prefs);
        ObservedOffer offer = new ObservedOffer("property|1|118413857", 1, "Princes", "QuintoAndar",
                320000, 600000, 2, url, "");
        PropertyHistoryEntry pending = repository.getForOffer(offer);
        assertFalse(pending.isPendingValidation());
        assertFalse(pending.hasUnverifiedHistory());
        assertEquals(2, pending.getPoints().size());
        assertEquals(1, repository.getTrackedListings(1).size());
        PropertyPageListing listing = repository.getTrackedListings(1).get(0);
        assertEquals("118413857", listing.getId());
        assertEquals(PropertyHistoryRepository.UNCHANGED,
                repository.recordObservation(1, listing, 3, PropertyListingMetadata.empty()));
        repository.markUnavailable(1, listing, 4);
        assertTrue(repository.isUnavailable(1, listing));
        assertTrue(new PropertyHistoryRepository(prefs).getForOffer(offer).isUnavailable());
        assertTrue(repository.getForOffer(offer).getPoints().isEmpty());

        PropertyListingMetadata verified = PropertyListingMetadata.verified("118413857", 520000, 40, 0, 0);
        PropertyPageListing available = PropertyPageMonitor.resolveCurrentListing(listing, verified);
        repository.recordObservation(1, available, 5, verified);
        PropertyHistoryEntry rebuilt = new PropertyHistoryRepository(prefs).getForOffer(offer);
        assertFalse(repository.isUnavailable(1, available));
        assertFalse(rebuilt.isUnavailable());
        assertFalse(rebuilt.isPendingValidation());
        assertFalse(rebuilt.hasPriceDrop());
        assertEquals(1, rebuilt.getPoints().size());
        assertEquals(520000d, rebuilt.getLatestPrice(0d), 0d);
        assertEquals(PropertyHistoryRepository.UNCHANGED,
                repository.recordObservation(1, available, 6, verified));
        PropertyListingMetadata reduction = PropertyListingMetadata.verified("118413857", 500000, 40, 0, 0);
        repository.recordObservation(1, PropertyPageMonitor.resolveCurrentListing(listing, reduction), 7, reduction);
        assertEquals(20000d, repository.getForOffer(offer).getPriceDropAmount(), 0d);
        assertEquals(2, new org.json.JSONArray(stored.get("entries")).getJSONObject(0)
                .getJSONObject("legacy_unverified").getJSONArray("points").length());
    }

    @Test
    public void newVerifiedHistoryIsNotQuarantinedOnNextRead() {
        PropertyHistoryRepository repository = new PropertyHistoryRepository(memoryPreferences(new java.util.HashMap<>()));
        PropertyPageListing listing = new PropertyPageListing("123", 27, 399000, "",
                PropertyPageClient.buildListingUrl("123"));
        PropertyListingMetadata metadata = PropertyListingMetadata.verified("123", 399000, 27, 0, 0);
        assertEquals(PropertyHistoryRepository.CREATED, repository.recordObservation(1, listing, 1, metadata));
        ObservedOffer offer = new ObservedOffer("property|1|123", 1, "", "", 399000, 400000, 1, listing.getUrl(), "");
        assertEquals(1, repository.getForOffer(offer).getPoints().size());
        assertFalse(repository.getForOffer(offer).hasUnverifiedHistory());
    }

    static android.content.SharedPreferences memoryPreferences(java.util.Map<String, String> values) {
        return (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(
                PropertyHistoryRepositoryTest.class.getClassLoader(),
                new Class<?>[]{android.content.SharedPreferences.class}, (proxy, method, args) -> {
                    if ("getString".equals(method.getName())) return values.getOrDefault((String) args[0], (String) args[1]);
                    if ("getBoolean".equals(method.getName())) return Boolean.parseBoolean(
                            values.getOrDefault((String) args[0], String.valueOf(args[1])));
                    if ("edit".equals(method.getName())) {
                        java.util.Map<String, String> pending = new java.util.HashMap<>();
                        return java.lang.reflect.Proxy.newProxyInstance(PropertyHistoryRepositoryTest.class.getClassLoader(),
                                new Class<?>[]{android.content.SharedPreferences.Editor.class}, (editor, action, params) -> {
                                    if ("putString".equals(action.getName()) || "putBoolean".equals(action.getName())) {
                                        pending.put((String) params[0], String.valueOf(params[1]));
                                        return editor;
                                    }
                                    if ("apply".equals(action.getName())) { values.putAll(pending); return null; }
                                    throw new UnsupportedOperationException(action.getName());
                                });
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    public void quarantinesLegacyOscillationWithoutDeletingOriginalData() throws Exception {
        JSONObject item = new JSONObject().put("url", PropertyPageClient.buildListingUrl("118413857", true))
                .put("listing_id", "118413857").put("first_publication_at", 123L)
                .put("points", new org.json.JSONArray("[{price:520000},{price:320000},{price:520000},{price:320000}]"));
        String original = item.toString();
        assertTrue(PropertyHistoryRepository.quarantineLegacyHistory(item));
        assertEquals(original, item.getJSONObject("legacy_unverified").toString());
        assertEquals(0, item.getJSONArray("points").length());
        assertEquals("pending", item.getString("validation_status"));
        assertEquals(0L, item.getLong("first_publication_at"));
        assertFalse(PropertyHistoryRepository.quarantineLegacyHistory(item));
        assertEquals(original, item.getJSONObject("legacy_unverified").toString());
    }

    @Test
    public void migrationDoesNotAlterLoftOrAlreadyValidatedHistory() throws Exception {
        JSONObject loft = new JSONObject().put("url", "https://loft.com.br/imovel/id")
                .put("points", new org.json.JSONArray("[{price:520000}]"));
        String original = loft.toString();
        assertFalse(PropertyHistoryRepository.quarantineLegacyHistory(loft));
        assertEquals(original, loft.toString());
        JSONObject valid = new JSONObject().put("url", PropertyPageClient.buildListingUrl("123"))
                .put("identity_validation_version", 1);
        assertFalse(PropertyHistoryRepository.quarantineLegacyHistory(valid));
    }

    @Test
    public void unavailableOrPendingHistoryNeverProducesDropBadge() {
        for (String status : Arrays.asList("unavailable", "pending")) {
            PropertyHistoryEntry entry = new PropertyHistoryEntry(1, "123", "", "", 1, 2, 0, true,
                    Arrays.asList(new PropertyHistoryPoint(1, 520000, 40),
                            new PropertyHistoryPoint(2, 320000, 40)), status, true);
            assertFalse(entry.hasPriceDrop());
            assertEquals(0d, entry.getPriceDropPercentage(), 0d);
            assertFalse(entry.hasPriceChange());
            assertEquals(0d, entry.getLatestPriceChangeAmount(), 0d);
            assertFalse(entry.isRecent(3));
        }
    }
    @Test
    public void recordsPriceReductionAsNewHistoryPoint() throws Exception {
        JSONObject previous = new JSONObject()
                .put("price", 414000d)
                .put("area", 27d);
        PropertyPageListing updated = new PropertyPageListing(
                "895590942", 27d, 399000d, "Studio", "");

        assertTrue(PropertyHistoryRepository.hasObservationChanged(previous, updated));
    }

    @Test
    public void doesNotDuplicateUnchangedHistoryPoint() throws Exception {
        JSONObject previous = new JSONObject()
                .put("price", 399000d)
                .put("area", 27d);
        PropertyPageListing unchanged = new PropertyPageListing(
                "895590942", 27d, 399000d, "Studio", "");

        assertFalse(PropertyHistoryRepository.hasObservationChanged(previous, unchanged));
    }

    @Test
    public void identifiesPriceDropForDashboardBadge() {
        PropertyHistoryEntry entry = new PropertyHistoryEntry(
                1L, "895590942", "Studio", "", 1L, 2L, 0L, false,
                Arrays.asList(
                        new PropertyHistoryPoint(1L, 414000d, 27d),
                        new PropertyHistoryPoint(2L, 399000d, 27d)));

        assertTrue(entry.hasPriceDrop());
        assertEquals(15000d, entry.getPriceDropAmount(), 0.001d);
        assertEquals(3.623d, entry.getPriceDropPercentage(), 0.001d);
    }

    @Test
    public void identifiesPriceIncreaseForDashboardBadge() {
        PropertyHistoryEntry entry = new PropertyHistoryEntry(
                1L, "895590942", "Studio", "", 1L, 3L, 0L, false,
                Arrays.asList(
                        new PropertyHistoryPoint(1L, 414000d, 27d),
                        new PropertyHistoryPoint(2L, 399000d, 27d),
                        new PropertyHistoryPoint(3L, 450000d, 27d)));

        assertFalse(entry.hasPriceDrop());
        assertTrue(entry.hasPriceChange());
        assertTrue(entry.hasPriceIncrease());
        assertEquals(51000d, entry.getLatestPriceChangeAmount(), 0.001d);
        assertEquals(12.781d, entry.getLatestPriceChangePercentage(), 0.001d);
    }
}
