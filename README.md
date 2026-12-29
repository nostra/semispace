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

### Serialization and storage

Serialization and storage are done by separate modules, which you need to add. They are found automatically.
`semispace-serializer-jackson` uses [jackson](https://github.com/fasterxml/jackson), and `semispace-storage-memory`
keeps the elements in memory:

```xml
    <dependencies>
        <dependency>
            <groupId>org.semispace</groupId>
            <artifactId>semispace-main</artifactId>
            <version>2.1.0</version>
        </dependency>
        <dependency>
            <groupId>org.semispace</groupId>
            <artifactId>semispace-serializer-jackson</artifactId>
            <version>2.1.0</version>
        </dependency>
        <dependency>
            <groupId>org.semispace</groupId>
            <artifactId>semispace-storage-memory</artifactId>
            <version>2.1.0</version>
        </dependency>
        <!-- Only needed if serializing to XML -->
        <dependency>
            <groupId>tools.jackson.dataformat</groupId>
            <artifactId>jackson-dataformat-xml</artifactId>
            <version>3.3.1</version>
        </dependency>
    </dependencies>
```

You can also make your own, by implementing `org.semispace.spi.SemiSpaceSerializer` or `org.semispace.spi.SpaceStorage`.
Supply it to `SemiSpace.retrieveSpace(..)`, or register it as a Java service. `semispace-storage-tests` has the tests
which a storage must pass.

#### Upgrading from 2.0.x

* Add the dependencies `semispace-serializer-jackson` and `semispace-storage-memory`.
* Import `JacksonSerializer` from `org.semispace.serializer.jackson`.
* If your application is a Java module, and mentions `JacksonSerializer`, it also needs
  `requires org.semispace.serializer.jackson`.
* `SemiSpaceSerializer` is moved to the package `org.semispace.spi`, and has new methods.
* `SemiSpace.readHolderById` is replaced by `findById`, and `findAllHolderIds` is removed.

### Allowing your own classes as actor payload

Serialized data names the classes to create when it is read. For security reasons, the payload of an actor message (and
any other value in a field declared as `Object`) is limited to SemiSpace types. In order to send instances of your own
classes, you need to allow the packages they are in:

```java
SemiSpaceInterface space = SemiSpace.retrieveSpace(JacksonSerializer.allowing("org.example"));
```

* Sub packages are included.
* Once packages are configured, elements stored directly in the space are limited in the same way. Without
  configuration, elements of any class can be stored, so configure this if untrusted data can reach the space.
* The space is shared, and the serializer is only used by the **first** call to `retrieveSpace`.
* Use `JacksonSerializer.allowingXml(..)` for XML.

A refused payload is not delivered to the actor. This is logged as an error naming the class.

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
