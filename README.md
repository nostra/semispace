# semispace

SemiSpace is a lightweight Open Source interpretation of Tuple Space / Object Space based on ideas from JavaSpaces. 

## Maven wrapper

Latest versions:
https://central.sonatype.com/artifact/org.apache.maven/apache-maven/versions

```
./mvnw wrapper:wrapper -Dmaven=3.10.3
```

## Installation

SemiSpace is distributed on Maven Central: https://central.sonatype.com/search?q=semispace-main.semispace.org

### Jackson packages for serialization

Serialization is now performed with [jackson](https://github.com/fasterxml/jackson), which currently gets
pulled in transitively. If you want to serialize to XML, you need the
extra dependency:

```xml
    <dependencies>
        <!-- Only needed if serializing to XML -->
        <dependency>
            <groupId>tools.jackson.dataformat</groupId>
            <artifactId>jackson-dataformat-xml</artifactId>
        </dependency>
    </dependencies>
```

### Jitpack (alternative to Maven Central)

You can use https://jitpack.io/#nostra/semispace to fetch the SemiSpace binaries. See
the [JitPack homepage](https://jitpack.io/) for details.

You need to merge the following settings together with your existing maven setup:

```
    <repositories>
        <repository>
            <id>jitpack.io</id>
            <url>https://jitpack.io</url>
        </repository>
    </repositories>

    <dependencies>
        <dependency>
            <groupId>com.github.nostra.semispace</groupId>
            <artifactId>semispace-main</artifactId>
            <version>2.0.0</version>
        </dependency>
    </dependencies>
``` 
