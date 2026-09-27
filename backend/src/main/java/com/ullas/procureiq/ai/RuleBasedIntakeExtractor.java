package com.ullas.procureiq.ai;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.ExtractionSource;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic fallback extractor. It runs when no LLM is configured or when the LLM output fails
 * validation. It handles the common shapes of an Indian procurement request: quantities, rupee
 * amounts in lakh/k/crore, relative and absolute dates, and a fixed list of cities.
 *
 * <p>Money and date phrases are blanked out of a working copy before the quantity is searched, so
 * "by 15 Oct" or "20 lakh" is never mistaken for a quantity.
 */
@Component
public class RuleBasedIntakeExtractor {

    private static final String MONTHS =
            "january|february|march|april|may|june|july|august|september|october|november|december"
                    + "|jan|feb|mar|apr|jun|jul|aug|sept|sep|oct|nov|dec";

    private static final Pattern MONEY_WITH_UNIT = Pattern.compile(
            "(?:₹|rs\\.?|inr)?\\s*(\\d[\\d,]*(?:\\.\\d+)?)\\s*(crores?|cr|lakhs?|lacs?|thousand|k|l)\\b");
    private static final Pattern MONEY_WITH_SYMBOL = Pattern.compile(
            "(?:₹|\\brs\\.?|\\binr)\\s*(\\d[\\d,]*(?:\\.\\d+)?)");
    /** "at 60 each", "12,000 per unit": no currency marker, but "each"/"per unit" makes it a price. */
    private static final Pattern BARE_PER_UNIT = Pattern.compile(
            "(?:\\bat\\s+|@\\s*)?\\b(\\d[\\d,]*(?:\\.\\d+)?)\\s*(?=(?:each|apiece|a piece)\\b"
                    + "|per\\s+(?:unit|piece|pc|item|seat|licen[cs]e|month|person)\\b|/\\s*(?:unit|piece|pc|each|seat|month)\\b)");
    private static final Pattern PER_UNIT_SUFFIX = Pattern.compile(
            "^\\s*(?:each|apiece|a piece|per\\s+\\w+|/\\s*\\w+)");

    private static final Pattern ISO_DATE = Pattern.compile("\\b(\\d{4})-(\\d{2})-(\\d{2})\\b");
    private static final Pattern DAY_MONTH = Pattern.compile(
            "\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(" + MONTHS + ")\\b\\.?(?:,?\\s+(\\d{4}))?");
    private static final Pattern MONTH_DAY = Pattern.compile(
            "\\b(" + MONTHS + ")\\b\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b(?:,?\\s+(\\d{4}))?");
    private static final Pattern RELATIVE = Pattern.compile(
            "\\b(?:in|within)\\s+(\\d{1,3}|a|an|one|two|three|four|five|six)\\s+(day|week|month)s?\\b");
    private static final Pattern NEXT_WEEK = Pattern.compile("\\bnext\\s+week\\b");
    private static final Pattern TOMORROW = Pattern.compile("\\btomorrow\\b");
    private static final Pattern END_OF_MONTH = Pattern.compile("\\bend\\s+of\\s+(?:the\\s+|this\\s+)?month\\b");

    private static final Pattern QUANTITY_AND_ITEM = Pattern.compile(
            "\\b(\\d{1,5})\\s*(?:x\\s+|nos?\\.?\\s+|units?\\s+of\\s+)?([a-z][a-z0-9\\-]*(?:\\s+[a-z0-9][a-z0-9\\-]*){0,5})");
    private static final Pattern WORD_QUANTITY = Pattern.compile(
            "\\b(a dozen|one|two|three|four|five|six|seven|eight|nine|ten|twelve|twenty|fifty|hundred)\\s+([a-z][a-z\\-]*(?:\\s+[a-z][a-z\\-]*){0,5})");

    private static final Set<String> TIME_UNITS = Set.of(
            "day", "days", "week", "weeks", "month", "months", "year", "years", "hrs", "hours", "pm", "am");
    private static final Set<String> ITEM_STOP_WORDS = Set.of(
            "for", "by", "in", "at", "to", "within", "before", "with", "under", "around", "about", "from",
            "per", "each", "budget", "and", "asap", "urgently", "please", "needed", "required", "delivered", "so", "that");

    private static final Map<String, Integer> NUMBER_WORDS = Map.ofEntries(
            Map.entry("a dozen", 12), Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3),
            Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7),
            Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("twelve", 12),
            Map.entry("twenty", 20), Map.entry("fifty", 50), Map.entry("hundred", 100), Map.entry("a", 1),
            Map.entry("an", 1));

    /** Insertion order is the tie-break when two categories match equally often. */
    private static final Map<Category, List<String>> CATEGORY_KEYWORDS = new LinkedHashMap<>();

    static {
        CATEGORY_KEYWORDS.put(Category.IT_HARDWARE, List.of(
                "laptop", "macbook", "desktop", "monitor", "keyboard", "mouse", "mice", "server", "printer",
                "headset", "tablet", "ipad", "router", "docking station", "dock", "webcam", "hard drive", "ssd", "phone"));
        CATEGORY_KEYWORDS.put(Category.SOFTWARE, List.of(
                "license", "licence", "subscription", "software", "saas", "seat", "jira", "slack", "microsoft 365",
                "office 365", "m365", "adobe", "zoom", "antivirus", "figma"));
        CATEGORY_KEYWORDS.put(Category.OFFICE_SUPPLIES, List.of(
                "paper", "pen", "stationery", "notebook", "toner", "cartridge", "stapler", "marker",
                "sticky note", "folder", "envelope", "a4"));
        CATEGORY_KEYWORDS.put(Category.FURNITURE, List.of(
                "chair", "desk", "table", "cabinet", "sofa", "workstation", "furniture", "shelf", "shelves", "locker"));
        CATEGORY_KEYWORDS.put(Category.FACILITIES_SERVICES, List.of(
                "cleaning", "housekeeping", "catering", "security guard", "guard", "maintenance", "pantry",
                "pest control", "repair", "event", "courier", "facility", "facilities"));
    }

    private static final Map<String, String> CITIES = new LinkedHashMap<>();

    static {
        CITIES.put("bangalore", "Bangalore");
        CITIES.put("bengaluru", "Bangalore");
        CITIES.put("blr", "Bangalore");
        CITIES.put("mumbai", "Mumbai");
        CITIES.put("bombay", "Mumbai");
        CITIES.put("pune", "Pune");
        CITIES.put("new delhi", "Delhi");
        CITIES.put("delhi", "Delhi");
        CITIES.put("gurgaon", "Gurgaon");
        CITIES.put("gurugram", "Gurgaon");
        CITIES.put("noida", "Noida");
        CITIES.put("hyderabad", "Hyderabad");
        CITIES.put("chennai", "Chennai");
        CITIES.put("kolkata", "Kolkata");
        CITIES.put("ahmedabad", "Ahmedabad");
    }

    private final Clock clock;

    public RuleBasedIntakeExtractor(Clock clock) {
        this.clock = clock;
    }

    public ExtractedIntake extract(String text) {
        String original = text == null ? "" : text.strip();
        String lower = original.toLowerCase(Locale.ROOT).replace('’', '\'');
        // Blank out matched spans in this copy so later patterns can't re-read them.
        StringBuilder work = new StringBuilder(lower);
        LocalDate today = LocalDate.now(clock);

        Money money = findMoney(lower, work);
        LocalDate neededBy = findDate(work, today);
        Category category = findCategory(lower);
        QuantityAndItem qi = findQuantityAndItem(work.toString(), original, lower.length() == original.length());

        String item = qi.item();
        if (item == null) {
            item = firstKeyword(lower, category);
        }

        return new ExtractedIntake(
                item,
                category,
                qi.quantity(),
                money != null && money.perUnit() ? money.amount() : null,
                money != null && !money.perUnit() ? money.amount() : null,
                neededBy,
                findCity(lower),
                ExtractionSource.RULES);
    }

    // ---- money ----------------------------------------------------------------------------

    private record Money(BigDecimal amount, boolean perUnit) {
    }

    private Money findMoney(String lower, StringBuilder work) {
        Matcher m = MONEY_WITH_UNIT.matcher(lower);
        BigDecimal amount = null;
        int start = -1;
        int end = -1;
        if (m.find()) {
            amount = parseNumber(m.group(1)).multiply(multiplier(m.group(2)));
            start = m.start();
            end = m.end();
        } else {
            m = MONEY_WITH_SYMBOL.matcher(lower);
            if (m.find()) {
                amount = parseNumber(m.group(1));
                start = m.start();
                end = m.end();
            } else {
                m = BARE_PER_UNIT.matcher(lower);
                if (m.find()) {
                    amount = parseNumber(m.group(1));
                    start = m.start();
                    end = m.end();
                }
            }
        }
        if (amount == null) {
            return null;
        }
        String after = lower.substring(end);
        Matcher suffix = PER_UNIT_SUFFIX.matcher(after);
        boolean perUnit = suffix.find();
        int blankTo = perUnit ? end + suffix.end() : end;
        blank(work, start, blankTo);
        return new Money(amount.stripTrailingZeros().setScale(2, java.math.RoundingMode.HALF_UP), perUnit);
    }

    private static BigDecimal parseNumber(String s) {
        return new BigDecimal(s.replace(",", ""));
    }

    private static BigDecimal multiplier(String unit) {
        return switch (unit) {
            case "crore", "crores", "cr" -> BigDecimal.valueOf(10_000_000);
            case "lakh", "lakhs", "lac", "lacs", "l" -> BigDecimal.valueOf(100_000);
            case "thousand", "k" -> BigDecimal.valueOf(1_000);
            default -> BigDecimal.ONE;
        };
    }

    // ---- dates ----------------------------------------------------------------------------

    private LocalDate findDate(StringBuilder work, LocalDate today) {
        String s = work.toString();
        Matcher m;

        if ((m = ISO_DATE.matcher(s)).find()) {
            LocalDate d = safeDate(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            if (d != null) {
                blank(work, m.start(), m.end());
                return d;
            }
        }
        if ((m = DAY_MONTH.matcher(s)).find()) {
            LocalDate d = resolveDayMonth(Integer.parseInt(m.group(1)), m.group(2), m.group(3), today);
            if (d != null) {
                blank(work, m.start(), m.end());
                return d;
            }
        }
        if ((m = MONTH_DAY.matcher(s)).find()) {
            LocalDate d = resolveDayMonth(Integer.parseInt(m.group(2)), m.group(1), m.group(3), today);
            if (d != null) {
                blank(work, m.start(), m.end());
                return d;
            }
        }
        if ((m = RELATIVE.matcher(s)).find()) {
            String n = m.group(1);
            int count = Character.isDigit(n.charAt(0)) ? Integer.parseInt(n) : NUMBER_WORDS.getOrDefault(n, 1);
            blank(work, m.start(), m.end());
            return switch (m.group(2)) {
                case "day" -> today.plusDays(count);
                case "week" -> today.plusWeeks(count);
                default -> today.plusMonths(count);
            };
        }
        if ((m = NEXT_WEEK.matcher(s)).find()) {
            blank(work, m.start(), m.end());
            return today.plusWeeks(1);
        }
        if ((m = TOMORROW.matcher(s)).find()) {
            blank(work, m.start(), m.end());
            return today.plusDays(1);
        }
        if ((m = END_OF_MONTH.matcher(s)).find()) {
            blank(work, m.start(), m.end());
            return YearMonth.from(today).atEndOfMonth();
        }
        return null;
    }

    /** "15 Oct" with no year means the next 15 Oct on or after today. */
    private static LocalDate resolveDayMonth(int day, String monthToken, String yearToken, LocalDate today) {
        int month = monthNumber(monthToken);
        if (yearToken != null) {
            return safeDate(Integer.parseInt(yearToken), month, day);
        }
        LocalDate d = safeDate(today.getYear(), month, day);
        if (d != null && d.isBefore(today)) {
            d = safeDate(today.getYear() + 1, month, day);
        }
        return d;
    }

    private static int monthNumber(String token) {
        return switch (token.substring(0, 3)) {
            case "jan" -> 1;
            case "feb" -> 2;
            case "mar" -> 3;
            case "apr" -> 4;
            case "may" -> 5;
            case "jun" -> 6;
            case "jul" -> 7;
            case "aug" -> 8;
            case "sep" -> 9;
            case "oct" -> 10;
            case "nov" -> 11;
            default -> 12;
        };
    }

    private static LocalDate safeDate(int year, int month, int day) {
        try {
            return LocalDate.of(year, month, day);
        } catch (DateTimeException e) {
            return null;
        }
    }

    // ---- quantity + item ------------------------------------------------------------------

    private record QuantityAndItem(Integer quantity, String item) {
    }

    private QuantityAndItem findQuantityAndItem(String work, String original, boolean sameLength) {
        Matcher m = QUANTITY_AND_ITEM.matcher(work);
        while (m.find()) {
            String firstWord = m.group(2).split("\\s+")[0];
            if (TIME_UNITS.contains(firstWord)) {
                continue;
            }
            int qty = Integer.parseInt(m.group(1));
            if (qty <= 0) {
                continue;
            }
            return new QuantityAndItem(qty, trimItem(m, 2, original, sameLength));
        }
        m = WORD_QUANTITY.matcher(work);
        while (m.find()) {
            String firstWord = m.group(2).split("\\s+")[0];
            if (TIME_UNITS.contains(firstWord) || ITEM_STOP_WORDS.contains(firstWord)) {
                continue;
            }
            return new QuantityAndItem(NUMBER_WORDS.get(m.group(1)), trimItem(m, 2, original, sameLength));
        }
        return new QuantityAndItem(null, null);
    }

    /** Keeps words up to the first stop word, using the original casing when offsets line up. */
    private static String trimItem(Matcher m, int group, String original, boolean sameLength) {
        String phrase = m.group(group);
        String[] words = phrase.split("\\s+");
        int keep = 0;
        for (String w : words) {
            if (ITEM_STOP_WORDS.contains(w)) {
                break;
            }
            keep++;
        }
        if (keep == 0) {
            return null;
        }
        String lowerItem = String.join(" ", java.util.Arrays.copyOf(words, keep));
        if (sameLength) {
            int start = m.start(group);
            String candidate = original.substring(start, Math.min(original.length(), start + lowerItem.length()));
            if (candidate.equalsIgnoreCase(lowerItem)) {
                return candidate;
            }
        }
        return lowerItem;
    }

    // ---- category + city ------------------------------------------------------------------

    private static Category findCategory(String lower) {
        Category best = null;
        int bestHits = 0;
        for (Map.Entry<Category, List<String>> e : CATEGORY_KEYWORDS.entrySet()) {
            int hits = 0;
            for (String kw : e.getValue()) {
                if (containsWord(lower, kw)) {
                    hits++;
                }
            }
            if (hits > bestHits) {
                best = e.getKey();
                bestHits = hits;
            }
        }
        return best;
    }

    private static String firstKeyword(String lower, Category category) {
        if (category == null) {
            return null;
        }
        for (String kw : CATEGORY_KEYWORDS.get(category)) {
            if (containsWord(lower, kw)) {
                return kw;
            }
        }
        return null;
    }

    private static String findCity(String lower) {
        for (Map.Entry<String, String> e : CITIES.entrySet()) {
            if (containsWord(lower, e.getKey())) {
                return e.getValue();
            }
        }
        return null;
    }

    /** Whole-word match that also accepts a plural "s"/"es" ("laptops", "licences"). */
    private static boolean containsWord(String text, String word) {
        return Pattern.compile("\\b" + Pattern.quote(word) + "(?:e?s)?\\b").matcher(text).find();
    }

    private static void blank(StringBuilder sb, int start, int end) {
        for (int i = start; i < end && i < sb.length(); i++) {
            sb.setCharAt(i, ' ');
        }
    }
}
