# Testing in intellij

Most tests can be run directly. Some need access to packages that IntelliJ does not open by itself, and fail with
`IllegalAccessException` or `InaccessibleObjectException`. Add this to VM options in the run configuration:
```
-ea
--add-opens org.semispace/org.semispace.actor=ALL-UNNAMED
--add-opens org.semispace/org.semispace.actor.example=ALL-UNNAMED
--add-opens org.semispace/org.semispace.admin=org.junit.platform.commons
--add-opens org.semispace/org.semispace.notification=org.junit.platform.commons
--add-opens org.semispace/org.semispace.take=org.junit.platform.commons
```
To get this in all new run configurations, add it to the JUnit template: *Run | Edit Configurations... |
Edit configuration templates... | JUnit*.

Warnings about `Unknown module` can be ignored. They come from the options for Maven in `pom.xml`, which IntelliJ also uses.

# Mutation tests

Run mutation tests with the following. Notice that you might
not want to run all tests.
```
./mvnw -DtargetTests='org.semispace.List*Test' test-compile org.pitest:pitest-maven:mutationCoverage
./mvnw -DtargetTests='org.semispace.take.*Test' test-compile org.pitest:pitest-maven:mutationCoverage
```
Then:
```
open semispace-main/target/pit-reports/index.html
```

