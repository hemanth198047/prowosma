# EXTERNAL CREDENTIALS REQUIRED

Written in session B30. **No provider below has been verified against a live account.** Setup links are from general knowledge and were not checked against each provider's current documentation this session. Pricing, exact permission names and redirect rules were not verified and are deliberately left out rather than guessed; read the provider's current documentation for those.

Never put a real secret in this file, in chat, in a ticket or in the database. Secrets are set only as server environment variables with the names shown. The Integrations hub reports whether each variable is present (never its value).

Adapter status: `EXISTING_UNVERIFIED` means code for this provider already existed in the repository but has never been run against a real account. `NOT_BUILT` means there is no adapter: the configuration screen and this guide exist, but nothing will sync.

Redirect address (OAuth providers): the address of your own Prowosma deployment's OAuth callback. The callback endpoints are not built yet for providers marked NOT_BUILT, so there is no address to register for them.

## Summary

| Provider | Auth | Adapter | Live verification |
|---|---|---|---|
| Google Workspace (Gmail, Calendar, Meet, Drive) | OAUTH2 | EXISTING_UNVERIFIED | PENDING |
| Microsoft 365 (Outlook, Teams, OneDrive, SharePoint) | OAUTH2 | EXISTING_UNVERIFIED | PENDING |
| Zoom | OAUTH2 | NOT_BUILT | PENDING |
| Slack | OAUTH2 | EXISTING_UNVERIFIED | PENDING |
| WhatsApp Business | API_KEY | NOT_BUILT | PENDING |
| DocuSign | OAUTH2 | NOT_BUILT | PENDING |
| Adobe Acrobat Sign | OAUTH2 | NOT_BUILT | PENDING |
| Xero | OAUTH2 | NOT_BUILT | PENDING |
| QuickBooks Online | OAUTH2 | NOT_BUILT | PENDING |
| Zoho Books | OAUTH2 | NOT_BUILT | PENDING |
| Tally | LOCAL_XML | NOT_BUILT | PENDING |
| Razorpay | API_KEY | NOT_BUILT | PENDING |
| Stripe | API_KEY | NOT_BUILT | PENDING |
| PayPal | OAUTH2 | NOT_BUILT | PENDING |
| Cashfree | API_KEY | NOT_BUILT | PENDING |
| Authorized banking provider | PROVIDER_SPECIFIC | NOT_BUILT | PENDING |
| Shopify | OAUTH2 | NOT_BUILT | PENDING |
| WooCommerce | API_KEY | NOT_BUILT | PENDING |
| GitHub | OAUTH2 | EXISTING_UNVERIFIED | PENDING |
| GitLab | OAUTH2 | EXISTING_UNVERIFIED | PENDING |
| Bitbucket | OAUTH2 | NOT_BUILT | PENDING |
| Jira | OAUTH2 | NOT_BUILT | PENDING |
| Confluence | OAUTH2 | NOT_BUILT | PENDING |
| Jenkins | API_KEY | NOT_BUILT | PENDING |
| Approved AI providers | API_KEY | EXISTING_UNVERIFIED | PENDING |

## Google Workspace (Gmail, Calendar, Meet, Drive)

- **Purpose:** Calendar and Meet links, mail and file access for each user who connects.
- **Category:** Productivity
- **Official setup page (not verified):** https://console.cloud.google.com/
- **Authentication:** OAUTH2
- **Adapter:** EXISTING_UNVERIFIED
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET
- **Environment variables:** `PROWOSMA_GOOGLE_WORKSPACE_CLIENT_ID`, `PROWOSMA_GOOGLE_WORKSPACE_CLIENT_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Microsoft 365 (Outlook, Teams, OneDrive, SharePoint)

- **Purpose:** Teams meetings and cards, Outlook calendar and mail, OneDrive and SharePoint files.
- **Category:** Productivity
- **Official setup page (not verified):** https://portal.azure.com/
- **Authentication:** OAUTH2
- **Adapter:** EXISTING_UNVERIFIED
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET, TENANT_ID
- **Environment variables:** `PROWOSMA_MICROSOFT_365_CLIENT_ID`, `PROWOSMA_MICROSOFT_365_CLIENT_SECRET`, `PROWOSMA_MICROSOFT_365_TENANT_ID`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Zoom

- **Purpose:** Create and read meetings and recordings.
- **Category:** Meetings
- **Official setup page (not verified):** https://marketplace.zoom.us/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET
- **Environment variables:** `PROWOSMA_ZOOM_CLIENT_ID`, `PROWOSMA_ZOOM_CLIENT_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Slack

- **Purpose:** Notifications and commands in Slack channels.
- **Category:** Messaging
- **Official setup page (not verified):** https://api.slack.com/apps
- **Authentication:** OAUTH2
- **Adapter:** EXISTING_UNVERIFIED
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET, SIGNING_SECRET
- **Environment variables:** `PROWOSMA_SLACK_CLIENT_ID`, `PROWOSMA_SLACK_CLIENT_SECRET`, `PROWOSMA_SLACK_SIGNING_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## WhatsApp Business

- **Purpose:** Customer messages and notifications using approved templates.
- **Category:** Messaging
- **Official setup page (not verified):** https://developers.facebook.com/docs/whatsapp
- **Authentication:** API_KEY
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** ACCESS_TOKEN, PHONE_NUMBER_ID, APP_SECRET
- **Environment variables:** `PROWOSMA_WHATSAPP_BUSINESS_ACCESS_TOKEN`, `PROWOSMA_WHATSAPP_BUSINESS_PHONE_NUMBER_ID`, `PROWOSMA_WHATSAPP_BUSINESS_APP_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Copy the keys the provider shows you.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## DocuSign

- **Purpose:** Send documents for legally recognised e-signature.
- **Category:** E-signature
- **Official setup page (not verified):** https://developers.docusign.com/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** INTEGRATION_KEY, SECRET_KEY
- **Environment variables:** `PROWOSMA_DOCUSIGN_INTEGRATION_KEY`, `PROWOSMA_DOCUSIGN_SECRET_KEY`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Adobe Acrobat Sign

- **Purpose:** Send documents for e-signature.
- **Category:** E-signature
- **Official setup page (not verified):** https://developer.adobe.com/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET
- **Environment variables:** `PROWOSMA_ADOBE_SIGN_CLIENT_ID`, `PROWOSMA_ADOBE_SIGN_CLIENT_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Xero

- **Purpose:** Sync invoices, bills, contacts and payments.
- **Category:** Accounting
- **Official setup page (not verified):** https://developer.xero.com/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET
- **Environment variables:** `PROWOSMA_XERO_CLIENT_ID`, `PROWOSMA_XERO_CLIENT_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## QuickBooks Online

- **Purpose:** Sync invoices, bills, customers and payments.
- **Category:** Accounting
- **Official setup page (not verified):** https://developer.intuit.com/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET
- **Environment variables:** `PROWOSMA_QUICKBOOKS_CLIENT_ID`, `PROWOSMA_QUICKBOOKS_CLIENT_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Zoho Books

- **Purpose:** Sync invoices, bills, contacts and payments.
- **Category:** Accounting
- **Official setup page (not verified):** https://api-console.zoho.com/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET
- **Environment variables:** `PROWOSMA_ZOHO_BOOKS_CLIENT_ID`, `PROWOSMA_ZOHO_BOOKS_CLIENT_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Tally

- **Purpose:** Exchange vouchers and ledgers with a Tally installation on your network.
- **Category:** Accounting
- **Official setup page (not verified):** https://tallysolutions.com/
- **Authentication:** LOCAL_XML
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** HOST, PORT, COMPANY_NAME
- **Environment variables:** `PROWOSMA_TALLY_HOST`, `PROWOSMA_TALLY_PORT`, `PROWOSMA_TALLY_COMPANY_NAME`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Copy the keys the provider shows you.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Razorpay

- **Purpose:** Collect payments and receive payment events.
- **Category:** Payments
- **Official setup page (not verified):** https://dashboard.razorpay.com/
- **Authentication:** API_KEY
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** KEY_ID, KEY_SECRET, WEBHOOK_SECRET
- **Environment variables:** `PROWOSMA_RAZORPAY_KEY_ID`, `PROWOSMA_RAZORPAY_KEY_SECRET`, `PROWOSMA_RAZORPAY_WEBHOOK_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Copy the keys the provider shows you.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Stripe

- **Purpose:** Collect payments and receive payment events.
- **Category:** Payments
- **Official setup page (not verified):** https://dashboard.stripe.com/
- **Authentication:** API_KEY
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** SECRET_KEY, WEBHOOK_SECRET
- **Environment variables:** `PROWOSMA_STRIPE_SECRET_KEY`, `PROWOSMA_STRIPE_WEBHOOK_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Copy the keys the provider shows you.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## PayPal

- **Purpose:** Collect payments and receive payment events.
- **Category:** Payments
- **Official setup page (not verified):** https://developer.paypal.com/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET, WEBHOOK_ID
- **Environment variables:** `PROWOSMA_PAYPAL_CLIENT_ID`, `PROWOSMA_PAYPAL_CLIENT_SECRET`, `PROWOSMA_PAYPAL_WEBHOOK_ID`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Cashfree

- **Purpose:** Collect payments and payouts.
- **Category:** Payments
- **Official setup page (not verified):** https://merchant.cashfree.com/
- **Authentication:** API_KEY
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** APP_ID, SECRET_KEY
- **Environment variables:** `PROWOSMA_CASHFREE_APP_ID`, `PROWOSMA_CASHFREE_SECRET_KEY`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Copy the keys the provider shows you.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Authorized banking provider

- **Purpose:** Bank statements and payment status. Needs a provider your bank or regulator approves; payments are never sent from here without separate approval.
- **Category:** Banking
- **Official setup page (not verified):** depends on the provider you choose
- **Authentication:** PROVIDER_SPECIFIC
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** defined by the provider you choose
- **Environment variables:** to be defined when a provider is chosen
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Copy the keys the provider shows you.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Shopify

- **Purpose:** Sync products, orders and stock.
- **Category:** Commerce
- **Official setup page (not verified):** https://partners.shopify.com/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** API_KEY, API_SECRET
- **Environment variables:** `PROWOSMA_SHOPIFY_API_KEY`, `PROWOSMA_SHOPIFY_API_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## WooCommerce

- **Purpose:** Sync products, orders and stock.
- **Category:** Commerce
- **Official setup page (not verified):** https://woocommerce.com/document/woocommerce-rest-api/
- **Authentication:** API_KEY
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CONSUMER_KEY, CONSUMER_SECRET, STORE_URL
- **Environment variables:** `PROWOSMA_WOOCOMMERCE_CONSUMER_KEY`, `PROWOSMA_WOOCOMMERCE_CONSUMER_SECRET`, `PROWOSMA_WOOCOMMERCE_STORE_URL`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Copy the keys the provider shows you.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## GitHub

- **Purpose:** Link commits and pull requests to issues; receive repository events.
- **Category:** Development
- **Official setup page (not verified):** https://github.com/settings/developers
- **Authentication:** OAUTH2
- **Adapter:** EXISTING_UNVERIFIED
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET, WEBHOOK_SECRET
- **Environment variables:** `PROWOSMA_GITHUB_CLIENT_ID`, `PROWOSMA_GITHUB_CLIENT_SECRET`, `PROWOSMA_GITHUB_WEBHOOK_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## GitLab

- **Purpose:** Import and link issues, commits and merge requests.
- **Category:** Development
- **Official setup page (not verified):** https://gitlab.com/-/user_settings/applications
- **Authentication:** OAUTH2
- **Adapter:** EXISTING_UNVERIFIED
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET, WEBHOOK_TOKEN
- **Environment variables:** `PROWOSMA_GITLAB_CLIENT_ID`, `PROWOSMA_GITLAB_CLIENT_SECRET`, `PROWOSMA_GITLAB_WEBHOOK_TOKEN`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Bitbucket

- **Purpose:** Link commits and pull requests.
- **Category:** Development
- **Official setup page (not verified):** https://bitbucket.org/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET
- **Environment variables:** `PROWOSMA_BITBUCKET_CLIENT_ID`, `PROWOSMA_BITBUCKET_CLIENT_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Jira

- **Purpose:** Import and sync issues.
- **Category:** Development
- **Official setup page (not verified):** https://developer.atlassian.com/console/myapps/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET
- **Environment variables:** `PROWOSMA_JIRA_CLIENT_ID`, `PROWOSMA_JIRA_CLIENT_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Confluence

- **Purpose:** Import pages.
- **Category:** Development
- **Official setup page (not verified):** https://developer.atlassian.com/console/myapps/
- **Authentication:** OAUTH2
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** CLIENT_ID, CLIENT_SECRET
- **Environment variables:** `PROWOSMA_CONFLUENCE_CLIENT_ID`, `PROWOSMA_CONFLUENCE_CLIENT_SECRET`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Add the redirect address of your Prowosma deployment when asked.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Jenkins

- **Purpose:** Record builds and deployments from your Jenkins server.
- **Category:** Development
- **Official setup page (not verified):** depends on the provider you choose
- **Authentication:** API_KEY
- **Adapter:** NOT_BUILT
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** BASE_URL, USER, API_TOKEN
- **Environment variables:** `PROWOSMA_JENKINS_BASE_URL`, `PROWOSMA_JENKINS_USER`, `PROWOSMA_JENKINS_API_TOKEN`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Copy the keys the provider shows you.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.

## Approved AI providers

- **Purpose:** Language-model features. Your organisation decides which provider is approved.
- **Category:** AI
- **Official setup page (not verified):** https://console.anthropic.com/
- **Authentication:** API_KEY
- **Adapter:** EXISTING_UNVERIFIED
- **Account needed:** an account with the provider that is allowed to create apps or API keys. Paid-plan requirements and prices: not verified.
- **Credentials to obtain:** API_KEY, BASE_URL, MODEL
- **Environment variables:** `PROWOSMA_AI_PROVIDER_API_KEY`, `PROWOSMA_AI_PROVIDER_BASE_URL`, `PROWOSMA_AI_PROVIDER_MODEL`
- **Required permissions:** not verified. Ask for the smallest permissions that cover what you will use, and read the provider's current documentation for their names.
- **Setup steps:**
  1. Sign in to the provider and create an app, integration or API key named "Prowosma".
  2. Copy the keys the provider shows you.
  3. Give the values to your server administrator, who sets the environment variables above and restarts the server.
  4. Open Integrations hub, choose the provider and press Test (this only checks the variables).
- **Sandbox testing:** use the provider's test or sandbox mode with test credentials first. Not done yet.
- **Production verification:** with a real account, run one harmless read, then one harmless write, check the sync log, and only then switch on real data. Not done yet.
