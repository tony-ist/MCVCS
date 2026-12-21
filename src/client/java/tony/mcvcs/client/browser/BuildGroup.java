package tony.mcvcs.client.browser;

import java.util.List;

import tony.mcvcs.network.BuildSummary;

/** The groups the builds overlay sorts builds into, top to bottom. Every build is in exactly one. */
public enum BuildGroup {
	/** Builds this player created. */
	MINE("My builds"),
	/** Everything else: builds other players created, and those nobody knows the author of. */
	OTHER("Other");

	private final String label;

	BuildGroup(String label) {
		this.label = label;
	}

	/** The group's name as the overlay shows it. */
	public String label() {
		return label;
	}

	private static BuildGroup of(BuildSummary build) {
		return build.mine() ? MINE : OTHER;
	}

	/** The ones of {@code builds} that are in this group, in the order they came. */
	List<BuildSummary> in(List<BuildSummary> builds) {
		return builds.stream().filter(build -> of(build) == this).toList();
	}
}
