package org.dynmap.hdmap;

import java.util.BitSet;
import java.util.Map;

import org.dynmap.Log;
import org.dynmap.renderer.CustomRenderer;
import org.dynmap.renderer.DynmapBlockState;
import org.dynmap.renderer.MapDataContext;
import org.dynmap.renderer.RenderPatch;

public class CustomBlockModel extends HDBlockModel {
    public CustomRenderer render;

    // Registration follows successful renderer setup as the final constructor step.
    // HDBlockModels.loadModels() serializes internal model loading.
    @SuppressWarnings("this-escape")
    public CustomBlockModel(DynmapBlockState bstate, BitSet databits, String classname, Map<String,String> classparm, String blockset) {
        super(blockset);
        try {
            Class<?> cls = Class.forName(classname);   /* Get class */
            render = (CustomRenderer) cls.getDeclaredConstructor().newInstance();
            if(render.initializeRenderer(HDBlockModels.pdf, bstate.blockName, databits, classparm) == false) {
                Log.severe("Error loading custom renderer - " + classname);
                render = null;
            }
            else {
                String[] tileEntityFields = render.getTileEntityFieldsNeeded();
                if(tileEntityFields != null) {
                    DynmapBlockState bbs = bstate.baseState;
                    for(int i = 0; i < bbs.getStateCount(); i++) {
                        if (databits.isEmpty() || databits.get(i)) {
                            DynmapBlockState bs = bbs.getState(i);
                            HDBlockModels.customModelsRequestingTileData.set(bs.globalStateIndex);
                        }
                    }
                }
                register(bstate, databits);
            }
        } catch (Exception x) {
            Log.severe("Error loading custom renderer - " + classname, x);
            render = null;
        }
    }

    @Override
    public int getTextureCount() {
        return render.getMaximumTextureCount(HDBlockModels.pdf);
    }

    public boolean isOnlyBlockStateSensitive() {
    	return render.isOnlyBlockStateSensitive();
    }
    private static final RenderPatch[] empty_list = new RenderPatch[0];

    public RenderPatch[] getMeshForBlock(MapDataContext ctx) {
        if(render != null)
            return render.getRenderPatchList(ctx);
        else
            return empty_list;
    }
    @Override
    public void removed(DynmapBlockState blk) {
        super.removed(blk);
        HDBlockModels.customModelsRequestingTileData.clear(blk.globalStateIndex);
    }
}
