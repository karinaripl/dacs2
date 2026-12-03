package com.trustworthyq.agents.collection.service;

import java.time.Year;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

final class RetentionEvents {
    private static final String YEAR = "[12][0-9]{3}";
    private static final String SPACE = "[\\p{Zs}\\t]*";
    private static final Pattern YEAR_TOKEN = Pattern.compile(YEAR);
    private static final Map<String, Pattern> LABELS = Map.of(
            "REPORTING_YEAR", pattern("(?:отч[её]тн(?:ый год|ого года|ый период)|reporting (?:year|period))"),
            "LAST_ACCOUNTING_USE_YEAR", pattern("(?:год последнего использования (?:для|при) составлени[яи] "
                    + "бухгалтерской(?: \\(финансовой\\))? отч[её]тности|year of last use (?:for|in) (?:preparing )?financial statements)"));

    private RetentionEvents() {}

    static Map<String, Set<Integer>> extract(String text) {
        var evidence = new LinkedHashMap<String, Set<Integer>>();
        LABELS.forEach((event, pattern) -> {
            var matches = pattern.matcher(text);
            var years = new TreeSet<Integer>();
            while (matches.find()) {
                var tokens = YEAR_TOKEN.matcher(matches.group(1));
                while (tokens.find()) years.add(Integer.parseInt(tokens.group()));
            }
            if (years.stream().anyMatch(year -> year <= Year.now().getValue())) evidence.put(event, years);
        });
        return evidence;
    }

    private static Pattern pattern(String label) {
        String separator = SPACE + "(?:[,/–—-]|\\b(?:и|или|or)\\b)" + SPACE;
        return Pattern.compile("(?iuU)\\b" + label + SPACE + "(?:[:=—–-]" + SPACE + ")?"
                + "(" + YEAR + "(?:" + separator + YEAR + "){0,7})(?![\\p{L}\\p{N}]|[./–—-][0-9])");
    }
}
