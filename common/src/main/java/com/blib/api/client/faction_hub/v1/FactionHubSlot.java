package com.blib.api.client.faction_hub.v1;

/**
 * Nov 29 - the four module buttons. [stated] "All 4 module buttons always show; selecting a module that is not
 * installed says to install that module to unlock it." So BLib knows all four - their order, colours and banner - and a
 * module only has to fill its page in.
 */
public enum FactionHubSlot {

    HUMAN("HUMAN", "avp_human", "AVP HUMAN", "MU/TH/UR 6000", FactionHubPalette.HUMAN),
    ALIEN("ALIEN", "avp_alien", "AVP ALIEN", "THE FAITHFUL", FactionHubPalette.ALIEN),
    PREDATOR("PREDATOR", "avp_predator", "AVP PREDATOR", "ANCIENT COUNCIL", FactionHubPalette.PREDATOR),
    PROMETHEUS("PROMETHEUS", "avp_prometheus", "AVP PROMETHEUS", "PROMETHEUS", FactionHubPalette.PROMETHEUS);

    private final String label;

    private final String modId;

    private final String modName;

    private final String banner;

    private final FactionHubPalette palette;

    FactionHubSlot(String label, String modId, String modName, String banner, FactionHubPalette palette) {
        this.label = label;
        this.modId = modId;
        this.modName = modName;
        this.banner = banner;
        this.palette = palette;
    }

    /** {@return the module button's text} */
    public String label() {
        return label;
    }

    public String modId() {
        return modId;
    }

    /** {@return the name used in "INSTALL AVP ..." on the locked page} */
    public String modName() {
        return modName;
    }

    /** {@return the striped banner under the cards} */
    public String banner() {
        return banner;
    }

    public FactionHubPalette palette() {
        return palette;
    }
}
