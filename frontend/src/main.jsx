import './utils/safeStorage'   // first: makes blocked or full browser storage harmless before anything reads it
import { installCompat } from './utils/compat'
import React from 'react'
import ReactDOM from 'react-dom/client'
import App from './App.jsx'
import './index.css'
import './styles/legacy-fixes.css'
import { Auth0Provider } from '@auth0/auth0-react'
import { AUTH0_DOMAIN, AUTH0_CLIENT_ID, shouldSkipAuth0RedirectCallback } from './config/auth0'
import { initErrorTracking, ErrorTrackingBoundary } from './config/errorTracking'
import { ErrorFallback } from './components/ErrorFallback.jsx'
import './i18n' // must run before any component using useTranslation() renders
import { applyDesign, currentDesign } from './utils/design'
import { applyPrefs } from './utils/prefs'
import { installStaleAppGuards } from './utils/staleApp'
import { installErrorReporting } from './utils/reportError'
import UpdateBanner from './components/UpdateBanner.jsx'

installCompat()

// Classic or New design (?design=classic|new, or the person's saved choice). New needs no extra download.
applyDesign(currentDesign())
applyPrefs()

// No-op unless VITE_SENTRY_DSN is set — see src/config/errorTracking.js.
initErrorTracking()
installStaleAppGuards()
installErrorReporting()

ReactDOM.createRoot(document.getElementById('root')).render(
  <React.StrictMode>
    <ErrorTrackingBoundary fallback={ErrorFallback}>
      <Auth0Provider
        domain={AUTH0_DOMAIN}
        clientId={AUTH0_CLIENT_ID}
        // Only /auth0/callback is an Auth0 return. Other pages that arrive with ?code=&state= (the Google Meet connection) are not Auth0's.
        skipRedirectCallback={shouldSkipAuth0RedirectCallback(window.location.pathname)}
        authorizationParams={{
          redirect_uri: `${window.location.origin}/auth0/callback`,
          scope: "openid profile email",
        }}
      >
        <App />
        <UpdateBanner />
      </Auth0Provider>
    </ErrorTrackingBoundary>
  </React.StrictMode>,
)
