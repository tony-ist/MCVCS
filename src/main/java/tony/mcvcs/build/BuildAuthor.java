package tony.mcvcs.build;

import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerPlayer;

/**
 * The player who created a build.
 *
 * @param uuid the player's UUID, which is what tells players apart
 * @param name the player's name when they created the build; only for people to read, since players can change it
 */
public record BuildAuthor(UUID uuid, String name) {
	public static final Codec<BuildAuthor> CODEC = RecordCodecBuilder.create(instance -> instance.group(
		UUIDUtil.STRING_CODEC.fieldOf("uuid").forGetter(BuildAuthor::uuid),
		Codec.STRING.fieldOf("name").forGetter(BuildAuthor::name)
	).apply(instance, BuildAuthor::new));

	public static BuildAuthor of(ServerPlayer player) {
		return new BuildAuthor(player.getUUID(), player.getGameProfile().name());
	}

	/** Whether this is {@code player}, whatever they are called now. */
	public boolean is(ServerPlayer player) {
		return uuid.equals(player.getUUID());
	}
}
