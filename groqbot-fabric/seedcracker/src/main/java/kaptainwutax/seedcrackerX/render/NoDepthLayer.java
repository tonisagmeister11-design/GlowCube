package kaptainwutax.seedcrackerX.render;

import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;

/**
 * 26.4 port: the render-pipeline API changed completely (renderpearl), so the custom
 * "no depth" pipeline was replaced by the vanilla line render type.
 */
public final class NoDepthLayer {
    private NoDepthLayer() {
    }

    public static final RenderType LINES_NO_DEPTH_LAYER = RenderTypes.lines();
}
