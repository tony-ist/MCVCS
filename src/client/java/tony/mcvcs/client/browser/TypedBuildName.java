package tony.mcvcs.client.browser;

import org.jspecify.annotations.Nullable;

import tony.mcvcs.build.Build;

/** What the overlay's windows make of a build name the player types: spaces are allowed and become dashes. */
final class TypedBuildName {
	/** Why a name cannot be given to a build, shown when it is refused. */
	private static final String RULE = "Start with a letter, and use only letters, digits, spaces, and _ + - .";

	private TypedBuildName() {
	}

	/** The name a build gets when {@code typed} is entered: the same with a dash for every space. */
	static String toBuildName(String typed) {
		return typed.replace(' ', '-');
	}

	/**
	 * Why no build can get the name {@code typed} makes, or null if one can: it has to be one a new build may have, and
	 * not that of a listed build, ignoring case. {@code renamed} is the build being renamed, whose own name does not
	 * count as taken, or null for a new build.
	 */
	static @Nullable String refusal(String typed, @Nullable String renamed) {
		String name = toBuildName(typed);
		if (!Build.isValidNewName(name)) {
			return RULE;
		}
		return BuildBrowser.builds().stream()
			.filter(existing -> existing.name().equalsIgnoreCase(name) && !existing.name().equals(renamed))
			.map(existing -> "Build " + existing.name() + " already exists. Choose another name")
			.findFirst().orElse(null);
	}
}
