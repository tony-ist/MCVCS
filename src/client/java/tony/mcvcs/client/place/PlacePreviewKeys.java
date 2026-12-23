package tony.mcvcs.client.place;

import java.util.Optional;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.KeybindResolver;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import tony.mcvcs.client.OverlayCommandSender;
import tony.mcvcs.build.Orientation;
import tony.mcvcs.client.place.PlacePreviewStatus.Status;
import tony.mcvcs.client.preview.PlacePreview;
import tony.mcvcs.client.preview.PreviewManager;
import tony.mcvcs.client.resize.ClientResize;
import tony.mcvcs.client.selection.SelectHotkey;
import tony.mcvcs.network.PlacePreviewMovePayload;
import tony.mcvcs.network.PlacePreviewTurnPayload;
import tony.mcvcs.build.BuildBox;
import org.jspecify.annotations.Nullable;

/**
 * The keys that line up the copy a {@code /vcs place} is showing, before {@code /vcs confirmPlace} puts it into the
 * world. They are the numpad by default and normal key mappings, so they can be rebound under Options, Controls,
 * Key Binds in the MCVCS category, and they do nothing while no copy is being shown.
 * <p>
 * Which way the copy goes is read off the box itself: the key presses are about the face of the box the player is
 * looking at, not about compass directions. {@code 8} pushes the copy away through the face in sight and {@code 2}
 * pulls it back, {@code 4} and {@code 6} slide it sideways along that face, left and right as the player sees it,
 * with no change of height. Looking at the top or the bottom of the box, or away from it altogether, those four go by
 * the side nearest the player instead, so a small copy that slips out from under the crosshair as it moves can still
 * be moved; from inside the box they go by the way the player is turned. {@code 7} and {@code 9} raise and lower the
 * copy, which needs no face at all. {@code 5} places it, running {@code /vcs confirmPlace} for the player, and says
 * why instead when the copy stands where it cannot be placed.
 * <p>
 * Pressing {@link #SCROLL} picks the axis the mouse wheel moves the copy along, see {@link ScrollAxis}, and keeps it
 * until the key is let go. Looking at a face of the box, any of the six, it is the axis through that face: a notch up
 * pushes the copy away through it, a notch down pulls it back. Looking at no face, or from inside the box, it is
 * whichever of X, Y and Z the player looks along most: a notch up moves the copy the way they look. The axis is drawn
 * while the key is held, see {@link PlacePreviewRenderer}. The wheel is taken over only while that key is held and a
 * copy is being shown, so it goes on changing the held item every other time, see {@code MouseHandlerMixin}.
 * <p>
 * While sprint is held the wheel turns the copy instead, a quarter turn a notch about its middle, and a left click
 * on one of its sides mirrors it across that side, see {@link #clicked}. Both are the game's own sprint and attack
 * keys, so they follow however those are bound.
 * <p>
 * While no copy is shown, the wheel and {@code 5} drag and commit the box of a {@code /vcs resize} instead, see
 * {@link ClientResize}.
 * <p>
 * Each press, and each notch of the wheel, moves one block. The client draws the copy in its new place at once and
 * tells the server where it went, see {@link PlacePreviewMovePayload}; nothing is put into the world until the
 * placement is confirmed.
 */
public final class PlacePreviewKeys {
	/** How far ahead, in blocks, the box can be and still be looked at; the same reach the select hotkey has. */
	private static final double RANGE = SelectHotkey.RANGE;
	/** How near a hit has to be to a side of the box, in blocks, to count as that side; a hit is on it exactly. */
	private static final double TOLERANCE = 1.0e-3;
	/** The faces {@code 8}, {@code 2}, {@code 4} and {@code 6} work off: the four sides, never the top or bottom. */
	private static final Direction[] SIDES = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
	/** The faces the wheel works off: every one of them, the top and the bottom included, which raise and lower. */
	private static final Direction[] FACES = Direction.values();

	/** Pushes the copy away from the player, through the side of the box they are looking at. */
	public static final KeyMapping AWAY = key("place_away", InputConstants.KEY_NUMPAD8);
	/** Pulls the copy back towards the player, the other way from {@link #AWAY}. */
	public static final KeyMapping CLOSER = key("place_closer", InputConstants.KEY_NUMPAD2);
	/** Slides the copy to the player's left along the side they are looking at, at the same height. */
	public static final KeyMapping LEFT = key("place_left", InputConstants.KEY_NUMPAD4);
	/** Slides the copy to the player's right, the other way from {@link #LEFT}. */
	public static final KeyMapping RIGHT = key("place_right", InputConstants.KEY_NUMPAD6);
	/** Raises the copy. */
	public static final KeyMapping UP = key("place_up", InputConstants.KEY_NUMPAD7);
	/** Lowers the copy. */
	public static final KeyMapping DOWN = key("place_down", InputConstants.KEY_NUMPAD9);
	/** Places the copy where it stands, as {@code /vcs confirmPlace} does. */
	public static final KeyMapping CONFIRM = key("place_confirm", InputConstants.KEY_NUMPAD5);
	/**
	 * Held down, the mouse wheel moves the copy away and back instead of changing the held item; left alt unless
	 * rebound, which nothing in vanilla uses. This one is held rather than pressed, so it has no action of its own.
	 */
	public static final KeyMapping SCROLL = key("place_scroll", InputConstants.KEY_LALT);

	private static final KeyMapping[] KEYS = {AWAY, CLOSER, LEFT, RIGHT, UP, DOWN, CONFIRM, SCROLL};

	/**
	 * The axis the wheel moves the copy along while {@link #SCROLL} is held, picked when it was pressed.
	 *
	 * @param away the way a notch up moves the copy
	 * @param face the face of the box that was looked at when it was picked, or null when it went by the player's view
	 */
	public record ScrollAxis(Direction away, @Nullable Direction face) {
	}

	/** The axis picked when {@link #SCROLL} was pressed, kept until it is let go. */
	private static @Nullable ScrollAxis scrollAxis;
	/** Whether the left button went down on a mirroring click and has not been let go since, see {@link #clicked}. */
	private static boolean mirrorClick;

	/** What a mirroring click says when it lands on the top or the bottom of the copy. */
	public static final String MIRROR_SIDE = "Look at a side of the copy to mirror it";
	/** What turning or mirroring says on a server whose MCVCS cannot follow it. */
	public static final String CANNOT_TURN = "This server's MCVCS is too old to turn copies";

	/** What {@code 5} says instead of placing when the copy stands where it cannot be placed; the reason follows. */
	public static final String REFUSED = "Can't place: ";
	/** The command {@code 5} runs, the same one the player would type. */
	private static final String CONFIRM_COMMAND = "vcs confirmPlace";

	private PlacePreviewKeys() {
	}

	/** The numpad digit keys, by digit. */
	private static final int[] NUMPAD = {
		InputConstants.KEY_NUMPAD0, InputConstants.KEY_NUMPAD1, InputConstants.KEY_NUMPAD2, InputConstants.KEY_NUMPAD3, InputConstants.KEY_NUMPAD4,
		InputConstants.KEY_NUMPAD5, InputConstants.KEY_NUMPAD6, InputConstants.KEY_NUMPAD7, InputConstants.KEY_NUMPAD8, InputConstants.KEY_NUMPAD9
	};

	/**
	 * The key {@code mapping} is bound to, named the way players know it: a keypad digit reads {@code Numpad 5}, which
	 * the game itself shows as a bare {@code 5}.
	 */
	public static Component keyName(KeyMapping mapping) {
		InputConstants.Key key = KeyMappingHelper.getBoundKeyOf(mapping);
		int code = key.getValue();
		if (key.getType() == InputConstants.Type.KEYBOARD) {
			// Not in digit order: numpad 0 comes after 9.
			for (int digit = 0; digit < NUMPAD.length; digit++) {
				if (NUMPAD[digit] == code) {
					return Component.literal("Numpad " + digit);
				}
			}
		}
		return mapping.getTranslatedKeyMessage();
	}

	private static KeyMapping key(String name, int code) {
		return new KeyMapping("key.mcvcs." + name, InputConstants.Type.KEYBOARD, code, SelectHotkey.CATEGORY);
	}

	/** Must run from the client entrypoint: key mappings can only be added before the options are loaded. */
	public static void register() {
		for (KeyMapping key : KEYS) {
			KeyMappingHelper.registerKeyMapping(key);
		}
		ClientTickEvents.END_CLIENT_TICK.register(PlacePreviewKeys::tick);
		// Chat messages from the server name these keys too, and are to call them what keyName does. The game sets its
		// own resolver while it starts, so ours goes in after that and leaves every other key to it.
		ClientLifecycleEvents.CLIENT_STARTED.register(client -> KeybindResolver.setKeyResolver(name -> {
			for (KeyMapping key : KEYS) {
				if (key.getName().equals(name)) {
					return () -> keyName(key);
				}
			}
			return KeyMapping.createNameSupplier(name);
		}));
	}

	private static void tick(Minecraft client) {
		if (scrollHeld(client)) {
			scrollAxis(client);
		} else {
			scrollAxis = null;
		}
		// Presses are queued until a tick looks at them, so several pressed within one tick all move the copy.
		while (AWAY.consumeClick()) {
			alongFace(client, true);
		}
		while (CLOSER.consumeClick()) {
			alongFace(client, false);
		}
		while (LEFT.consumeClick()) {
			acrossFace(client, true);
		}
		while (RIGHT.consumeClick()) {
			acrossFace(client, false);
		}
		while (UP.consumeClick()) {
			move(client, Direction.UP);
		}
		while (DOWN.consumeClick()) {
			move(client, Direction.DOWN);
		}
		while (CONFIRM.consumeClick()) {
			confirm(client);
		}
	}

	/**
	 * A turn of the mouse wheel, {@code amount} notches up being positive: moves the copy a block along the
	 * {@link ScrollAxis}, {@link ScrollAxis#away} for a notch up and back the other way for a notch down.
	 * <p>
	 * Answers whether the wheel was taken over, which it is only while {@link #SCROLL} is held over a copy being
	 * shown with no screen open.
	 */
	public static boolean scrolled(Minecraft client, double amount) {
		if (amount == 0.0 || client.gui.screen() != null) {
			return false;
		}
		// Sprint held, the wheel turns the copy instead, a quarter turn a notch: clockwise as seen from above for up.
		if (turnHeld(client)) {
			turn(client, Orientation.of(amount > 0.0 ? Rotation.CLOCKWISE_90 : Rotation.COUNTERCLOCKWISE_90));
			return true;
		}
		if (!SCROLL.isDown()) {
			return false;
		}
		// With no copy shown the wheel drags the box a /vcs resize is showing, if any.
		if (PreviewManager.place() == null) {
			return ClientResize.scrolled(client, amount);
		}

		// The key can go down and the wheel turn before a tick has picked the axis, so it is picked here as well.
		ScrollAxis axis = scrollAxis(client);
		if (axis != null) {
			Direction direction = amount > 0.0 ? axis.away() : axis.away().getOpposite();
			if (move(client, direction)) {
				// Drawn sliding there rather than jumping, see PlacePreviewMotion.
				PlacePreviewMotion.moved(PreviewManager.place(), direction);
			}
		}
		return true;
	}

	/**
	 * A left click, before the game acts on it: with sprint held and a side of the copy in sight, mirrors the copy
	 * across that side, so what was nearest it ends up farthest. Looking at its top or bottom it says to look at a side
	 * instead, a copy only being mirrored sideways. Either way the click is taken, and so is holding the button down
	 * afterwards, see {@link #holdingMirrorClick}, so no block behind the copy is hit.
	 * <p>
	 * Answers whether the click was taken; it is left alone while sprint is not held or the copy is not in sight.
	 */
	public static boolean clicked(Minecraft client) {
		if (client.gui.screen() != null || !turnHeld(client)) {
			return false;
		}
		LocalPlayer player = client.player;
		Direction face = faceLookedAt(aabb(PreviewManager.place().box()), player.getEyePosition(), player.getViewVector(1.0f), FACES);
		if (face == null) {
			return false;
		}
		mirrorClick = true;
		if (face.getAxis() == Direction.Axis.Y) {
			player.sendOverlayMessage(Component.literal(MIRROR_SIDE).withStyle(ChatFormatting.RED));
			return true;
		}
		turn(client, Orientation.of(face.getAxis() == Direction.Axis.X ? Mirror.FRONT_BACK : Mirror.LEFT_RIGHT));
		return true;
	}

	/**
	 * Whether the left button is still held from a click {@link #clicked} took, so holding it must not go on to break
	 * the block behind the copy. {@code down} is whether the button is held this tick; letting go ends it.
	 */
	public static boolean holdingMirrorClick(boolean down) {
		if (!down) {
			mirrorClick = false;
		}
		return mirrorClick;
	}

	/** Whether sprint is held over a copy shown here with no screen open, so the axis it turns about is drawn. */
	public static boolean turnShown(Minecraft client) {
		return client.gui.screen() == null && turnHeld(client);
	}

	/** Whether sprint is held over a copy shown in the player's dimension, so the wheel turns it and a click mirrors it. */
	private static boolean turnHeld(Minecraft client) {
		PlacePreview preview = PreviewManager.place();
		LocalPlayer player = client.player;
		return client.options.keySprint.isDown() && preview != null && player != null
			&& preview.dimension().equals(player.level().dimension());
	}

	/**
	 * Turns or mirrors the copy by {@code step}, on top of however it faces already, about its middle, and tells the
	 * server which way it faces now and where it stands. A server too old to hear of it is not asked, and the player
	 * is told instead.
	 */
	private static void turn(Minecraft client, Orientation step) {
		PlacePreview preview = PreviewManager.place();
		LocalPlayer player = client.player;
		if (preview == null || player == null) {
			return;
		}
		if (!ClientPlayNetworking.canSend(PlacePreviewTurnPayload.TYPE)) {
			player.sendOverlayMessage(Component.literal(CANNOT_TURN).withStyle(ChatFormatting.RED));
			return;
		}

		Orientation orientation = preview.orientation().then(step);
		BuildBox box = PreviewManager.turnPlace(orientation);
		PlacePreview turned = PreviewManager.place();
		if (box == null || turned == null) {
			return;
		}
		// Drawn turning or flipping there rather than jumping, see PlacePreviewMotion.
		PlacePreviewMotion.turned(preview, turned, step);
		ClientPlayNetworking.send(new PlacePreviewTurnPayload(box.min(), orientation));
		PlacePreviewStatus.refresh(client);
		announce(client);
	}

	/** The axis the wheel moves the copy along, or null while {@link #SCROLL} is not held over a copy shown here. */
	public static @Nullable ScrollAxis scrollAxis() {
		return scrollAxis;
	}

	/** Whether {@link #SCROLL} is held over a copy shown in the player's dimension, with no screen open. */
	private static boolean scrollHeld(Minecraft client) {
		PlacePreview preview = PreviewManager.place();
		LocalPlayer player = client.player;
		return client.gui.screen() == null && SCROLL.isDown() && preview != null && player != null
			&& preview.dimension().equals(player.level().dimension());
	}

	/** The axis kept since {@link #SCROLL} was pressed, picked now if none is yet; null when the key is not held. */
	private static @Nullable ScrollAxis scrollAxis(Minecraft client) {
		if (!scrollHeld(client)) {
			return null;
		}
		if (scrollAxis == null) {
			LocalPlayer player = client.player;
			Vec3 look = player.getViewVector(1.0f);
			Direction face = faceLookedAt(aabb(PreviewManager.place().box()), player.getEyePosition(), look, FACES);
			// The face in sight looks back at the player, so moving away from them goes the other way.
			scrollAxis = face != null ? new ScrollAxis(face.getOpposite(), face) : new ScrollAxis(Direction.getApproximateNearest(look), null);
		}
		return scrollAxis;
	}

	/**
	 * {@code 5}: places the copy where it stands. The client knows what the server would refuse, see
	 * {@link PlacePreviewStatus}, so a copy that cannot go there says why instead of running a command that is bound
	 * to fail; what the client cannot tell, the server still has the last word on.
	 */
	private static void confirm(Minecraft client) {
		PlacePreview preview = PreviewManager.place();
		LocalPlayer player = client.player;
		if (preview == null) {
			// With no copy shown, 5 commits the box a /vcs resize is showing, if any.
			ClientResize.confirm(client);
			return;
		}
		if (player == null) {
			return;
		}

		String reason = refusal();
		if (reason != null) {
			player.sendOverlayMessage(Component.literal(REFUSED + reason).withStyle(ChatFormatting.RED));
			return;
		}
		OverlayCommandSender.run(CONFIRM_COMMAND);
	}

	/** Why the copy being shown cannot be placed where it stands, or null if it can, or no copy is shown, or the client cannot tell. */
	public static @Nullable String refusal() {
		PlacePreview preview = PreviewManager.place();
		Status status = PlacePreviewStatus.status();
		return preview == null || status == null || !status.box().equals(preview.box()) ? null : status.reason();
	}

	/** {@code 8} and {@code 2}: through the side of the box in sight, away from the player or back towards them. */
	private static void alongFace(Minecraft client, boolean away) {
		Direction face = facing(client);
		if (face != null) {
			// The face in sight looks back at the player, so moving away from them goes the other way.
			move(client, away ? face.getOpposite() : face);
		}
	}

	/** {@code 4} and {@code 6}: sideways along the side of the box in sight, left or right as the player sees it. */
	private static void acrossFace(Minecraft client, boolean left) {
		Direction face = facing(client);
		if (face != null) {
			// Looking at the north side, the player faces south, and their left hand points east.
			Direction forward = face.getOpposite();
			move(client, left ? forward.getCounterClockWise() : forward.getClockWise());
		}
	}

	/** The side of the copy's box the keys work off, {@link #SIDES} only; null when no copy is being shown. */
	private static @Nullable Direction facing(Minecraft client) {
		return facing(client, SIDES);
	}

	/**
	 * Which of {@code faces} of the copy's box the moves go by: the one the player is looking at, or, with none of
	 * them in sight, the {@link #nearestFace} to the player. Null only when no copy is being shown here.
	 */
	private static @Nullable Direction facing(Minecraft client, Direction[] faces) {
		PlacePreview preview = PreviewManager.place();
		LocalPlayer player = client.player;
		if (preview == null || player == null || !preview.dimension().equals(player.level().dimension())) {
			return null;
		}

		AABB aabb = aabb(preview.box());
		Vec3 eye = player.getEyePosition();
		Vec3 look = player.getViewVector(1.0f);
		Direction face = faceLookedAt(aabb, eye, look, faces);
		if (face != null) {
			return face;
		}
		// The sides go by the way the player is turned alone, which still says something looking straight up or down.
		Vec3 ahead = faces == SIDES ? Vec3.directionFromRotation(0.0f, player.getYRot()) : look;
		return nearestFace(aabb, eye, ahead, faces);
	}

	/**
	 * Which of {@code faces} of {@code aabb} the player at {@code eye} is nearest to, for when they are not looking at
	 * any: of the faces they stand outside of, the one they are farthest out from, which is the one they see most of.
	 * <p>
	 * Standing outside of none of them, inside the box or right above or below it for the sides, there is no face
	 * before them, so it goes by where they look, {@code ahead}: the face behind them, as if they were looking at it
	 * from outside, so away from them is still the way they look.
	 */
	public static Direction nearestFace(AABB aabb, Vec3 eye, Vec3 ahead, Direction[] faces) {
		Direction nearest = null;
		double farthestOut = 0.0;
		for (Direction face : faces) {
			double out = outside(eye, aabb, face);
			if (out > farthestOut) {
				nearest = face;
				farthestOut = out;
			}
		}
		if (nearest != null) {
			return nearest;
		}

		Direction behind = faces[0];
		double mostBehind = Double.NEGATIVE_INFINITY;
		for (Direction face : faces) {
			double along = -(face.getStepX() * ahead.x + face.getStepY() * ahead.y + face.getStepZ() * ahead.z);
			if (along > mostBehind) {
				behind = face;
				mostBehind = along;
			}
		}
		return behind;
	}

	/** How far {@code point} is out past the plane the {@code face} of {@code aabb} lies in; negative on the inside. */
	private static double outside(Vec3 point, AABB aabb, Direction face) {
		return switch (face) {
			case NORTH -> aabb.minZ - point.z;
			case SOUTH -> point.z - aabb.maxZ;
			case WEST -> aabb.minX - point.x;
			case EAST -> point.x - aabb.maxX;
			case DOWN -> aabb.minY - point.y;
			case UP -> point.y - aabb.maxY;
		};
	}

	/** Slides the copy one block {@code direction}; answers whether it moved. */
	private static boolean move(Minecraft client, Direction direction) {
		PlacePreview preview = PreviewManager.place();
		LocalPlayer player = client.player;
		// A copy left standing in another dimension is neither seen nor moved from here.
		if (preview == null || player == null || !preview.dimension().equals(player.level().dimension())) {
			return false;
		}

		BlockPos min = preview.box().min().relative(direction);
		PreviewManager.movePlace(min);
		ClientPlayNetworking.send(new PlacePreviewMovePayload(min));

		// The move changed what the copy stands over, and the message about to be sent reports it.
		PlacePreviewStatus.refresh(client);
		announce(client);
		return true;
	}

	/**
	 * Puts on the action bar why the copy could not be placed where it stands, or clears it when it could, so an
	 * earlier reason or hint does not linger once a move has made it stale. Said when the copy first appears and again
	 * after every move; how to move and place it is always on screen, see {@link PlacePreviewHint}.
	 */
	public static void announce(Minecraft client) {
		PlacePreview preview = PreviewManager.place();
		LocalPlayer player = client.player;
		if (preview == null || player == null) {
			return;
		}

		Status status = PlacePreviewStatus.status();
		String reason = status == null || !status.box().equals(preview.box()) ? null : status.reason();
		player.sendOverlayMessage(reason == null ? Component.empty() : Component.literal(reason).withStyle(ChatFormatting.RED));
	}

	/**
	 * Which side of {@code aabb} the ray from {@code eye} along {@code look} hits within {@link #RANGE} blocks, or
	 * null when it hits the top, the bottom or nothing at all. What the keys go by, see {@link #SIDES}.
	 */
	public static @Nullable Direction sideLookedAt(AABB aabb, Vec3 eye, Vec3 look) {
		return faceLookedAt(aabb, eye, look, SIDES);
	}

	/**
	 * Which of {@code faces} of {@code aabb} the ray from {@code eye} along {@code look} hits within {@link #RANGE}
	 * blocks, or null when it hits a face left out of {@code faces} or nothing at all.
	 * <p>
	 * The hit is a point on the surface of the box, so the face it belongs to is the one whose plane the point lies
	 * in; a hit along an edge lies in two, and the nearer plane wins. A player standing inside the box has no face
	 * in sight, since a ray that starts inside never enters.
	 */
	public static @Nullable Direction faceLookedAt(AABB aabb, Vec3 eye, Vec3 look, Direction[] faces) {
		Optional<Vec3> hit = aabb.clip(eye, eye.add(look.normalize().scale(RANGE)));
		if (hit.isEmpty()) {
			return null;
		}

		Vec3 point = hit.get();
		Direction nearest = null;
		double nearestDistance = TOLERANCE;
		for (Direction face : faces) {
			double distance = distanceTo(point, aabb, face);
			if (distance < nearestDistance) {
				nearest = face;
				nearestDistance = distance;
			}
		}
		return nearest;
	}

	/** How far {@code point} is from the plane the {@code face} of {@code aabb} lies in. */
	private static double distanceTo(Vec3 point, AABB aabb, Direction face) {
		return switch (face) {
			case NORTH -> Math.abs(point.z - aabb.minZ);
			case SOUTH -> Math.abs(point.z - aabb.maxZ);
			case WEST -> Math.abs(point.x - aabb.minX);
			case EAST -> Math.abs(point.x - aabb.maxX);
			case DOWN -> Math.abs(point.y - aabb.minY);
			case UP -> Math.abs(point.y - aabb.maxY);
		};
	}

	/** The box as the blocks it covers, the whole of the outermost ones included. */
	public static AABB aabb(BuildBox box) {
		return AABB.encapsulatingFullBlocks(box.min(), box.max());
	}
}
