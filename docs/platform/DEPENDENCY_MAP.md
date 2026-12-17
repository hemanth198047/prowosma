# Dependency Map (initial)
- Frontend (`frontend/package.json`): react 19, react-router 7, axios, recharts, FullCalendar, dnd-kit, i18next, jspdf, docx, @stomp/stompjs, sockjs-client, Sentry, Auth0 React; tests vitest, Testing Library, Playwright, axe-core.
- Backend (`backend/build.gradle`): Spring Boot 4.0.6 (webmvc, security, validation, websocket, data-mongodb), SAML2 service provider (repo: build.shibboleth.net), springdoc 2.8.13, Stripe 33.1.1, Mongo driver 5.7.0, Resend email, jacoco.
- Module dependencies: crm → config/tenant, EmailService, uma Google connection (calendar); uma/meetingassistant → integration, STT server (tools/stt-server); all controllers → WorkspaceFilter/RoleGuardFilter.
- External services: MongoDB, Stripe, Resend/SMTP, Google (Meet/Calendar), Microsoft Teams, Fireflies, Sentry, OTel collector, RabbitMQ (Dockerfile), Ollama (optional local AI).
- License review of dependencies: not yet done (Part 48 pending).
