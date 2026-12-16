package tony.mcvcs.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.PictureInPictureRendererRegistry;

import tony.mcvcs.client.browser.BuildBrowser;
import tony.mcvcs.client.browser.BuildBrowserKey;
import tony.mcvcs.client.browser.BuildPreviewRenderer;
import tony.mcvcs.client.browser.CreateBuildScreen;

import tony.mcvcs.client.diff.DiffHighlightRenderer;
import tony.mcvcs.client.diff.DiffManager;
import tony.mcvcs.client.config.ClientConfig;
import tony.mcvcs.client.label.BuildLabelRenderer;
import tony.mcvcs.client.place.ClientUndo;
import tony.mcvcs.client.place.PlacePreviewBlocks;
import tony.mcvcs.client.place.PlacePreviewHint;
import tony.mcvcs.client.place.PlacePreviewKeys;
import tony.mcvcs.client.place.PlacePreviewRenderer;
import tony.mcvcs.client.place.PlacePreviewStatus;
import tony.mcvcs.client.preview.PreviewManager;
import tony.mcvcs.client.build.ClientPlacements;
import tony.mcvcs.client.resize.ClientResize;
import tony.mcvcs.client.resize.ResizeRenderer;
import tony.mcvcs.client.selection.PendingClickHighlight;
import tony.mcvcs.client.selection.PendingClickPunch;
import tony.mcvcs.client.selection.SelectHotkey;
import tony.mcvcs.client.selection.SelectionBoxRenderer;

public class MCVCSClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ClientConfig.register();
		PreviewManager.register();
		DiffManager.register();
		ClientPlacements.register();
		SelectionBoxRenderer.register();
		SelectHotkey.register();
		PendingClickHighlight.register();
		PendingClickPunch.register();
		PlacePreviewKeys.register();
		PlacePreviewStatus.register();
		PlacePreviewRenderer.register();
		PlacePreviewBlocks.register();
		PlacePreviewHint.register();
		ClientUndo.register();
		ClientResize.register();
		ResizeRenderer.register();
		BuildLabelRenderer.register();
		DiffHighlightRenderer.register();
		BuildBrowser.register();
		CreateBuildScreen.register();
		BuildBrowserKey.register();
		VersionCheckClient.register();
		OverlayCommandSender.register();
		PictureInPictureRendererRegistry.register(context -> new BuildPreviewRenderer(context.bufferSource()));
	}
}
