package com.prowosma.backend.accounting.core;

import java.util.List;

/** A small, general-purpose starting chart of accounts. Not a statutory chart: country-specific charts and tax accounts come with the tax modules. */
public final class DefaultChart {
    private DefaultChart() {}

    public record Row(String code, String name, AccRootType type, String parent, boolean group) {}

    private static Row r(String c, String n, AccRootType t, String p, boolean g) { return new Row(c, n, t, p, g); }

    public static final List<Row> ROWS = List.of(
        r("1000", "Assets", AccRootType.ASSET, null, true),
        r("1100", "Cash and bank", AccRootType.ASSET, "1000", true),
        r("1110", "Cash in hand", AccRootType.ASSET, "1100", false),
        r("1120", "Bank account", AccRootType.ASSET, "1100", false),
        r("1200", "Accounts receivable", AccRootType.ASSET, "1000", false),
        r("1300", "Inventory", AccRootType.ASSET, "1000", false),
        r("1400", "Prepaid expenses", AccRootType.ASSET, "1000", false),
        r("1500", "Fixed assets", AccRootType.ASSET, "1000", false),
        r("2000", "Liabilities", AccRootType.LIABILITY, null, true),
        r("2100", "Accounts payable", AccRootType.LIABILITY, "2000", false),
        r("2200", "Taxes payable", AccRootType.LIABILITY, "2000", false),
        r("2300", "Accrued expenses", AccRootType.LIABILITY, "2000", false),
        r("2400", "Loans", AccRootType.LIABILITY, "2000", false),
        r("3000", "Equity", AccRootType.EQUITY, null, true),
        r("3100", "Owner's capital", AccRootType.EQUITY, "3000", false),
        r("3200", "Retained earnings", AccRootType.EQUITY, "3000", false),
        r("4000", "Income", AccRootType.INCOME, null, true),
        r("4100", "Sales", AccRootType.INCOME, "4000", false),
        r("4200", "Service income", AccRootType.INCOME, "4000", false),
        r("4900", "Other income", AccRootType.INCOME, "4000", false),
        r("5000", "Expenses", AccRootType.EXPENSE, null, true),
        r("5100", "Cost of goods sold", AccRootType.EXPENSE, "5000", false),
        r("5200", "Salaries and wages", AccRootType.EXPENSE, "5000", false),
        r("5300", "Rent", AccRootType.EXPENSE, "5000", false),
        r("5400", "Utilities", AccRootType.EXPENSE, "5000", false),
        r("5500", "Marketing", AccRootType.EXPENSE, "5000", false),
        r("5600", "Software and subscriptions", AccRootType.EXPENSE, "5000", false),
        r("5700", "Professional fees", AccRootType.EXPENSE, "5000", false),
        r("5800", "Depreciation", AccRootType.EXPENSE, "5000", false),
        r("5900", "Other expenses", AccRootType.EXPENSE, "5000", false)
    );
}
