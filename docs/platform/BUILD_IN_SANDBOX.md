# Building and testing the backend in the restricted Claude sandbox
The sandbox blocks `services.gradle.org` and `build.shibboleth.net`. The repo build is NOT modified; use an external init script (copy in `sandbox-gradle-init.gradle.txt`) and the installed system Gradle (8.14.3):

```
cp docs/platform/sandbox-gradle-init.gradle.txt /tmp/init.gradle
cd backend
TEST_MONGO_JAVA=true gradle -I /tmp/init.gradle test --no-daemon --continue
```
The init script resolves plugins/dependencies from Maven Central and excludes the SAML library plus `SamlConfig.java` and `SsoController.java` (their dependencies come from the blocked Shibboleth repo). So **SAML/SSO code is never compiled or tested in the sandbox**. Tests use an in-memory Mongo-compatible server, not a real MongoDB. On a normal machine use `./gradlew test` unchanged.
