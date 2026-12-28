import org.semispace.spi.SemiSpaceSerializer;

module org.semispace {
    requires static java.desktop;

    requires transitive org.semispace.spi;
    requires org.slf4j;

    uses SemiSpaceSerializer;

    // --- exports: everything reachable from a public signature -------------
    exports org.semispace;
    exports org.semispace.actor;
    exports org.semispace.admin;
    exports org.semispace.event;

    // Messages of actors and admin are read by the serializer. The module is not present when it is not used.
    opens org.semispace to tools.jackson.databind;
    opens org.semispace.actor to tools.jackson.databind;
    opens org.semispace.admin to tools.jackson.databind;
}
