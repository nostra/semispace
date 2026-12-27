module org.semispace {
    requires static java.desktop;

    requires transitive org.semispace.spi;
    requires org.slf4j;
    requires tools.jackson.core;
    requires tools.jackson.databind;
    requires static tools.jackson.dataformat.xml;

    // --- exports: everything reachable from a public signature -------------
    exports org.semispace;
    exports org.semispace.actor;
    exports org.semispace.admin;
    exports org.semispace.event;

    opens org.semispace to tools.jackson.databind;
    opens org.semispace.actor to tools.jackson.databind;
    opens org.semispace.admin to tools.jackson.databind;
}
