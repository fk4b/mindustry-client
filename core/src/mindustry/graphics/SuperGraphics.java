package mindustry.graphics;

import arc.*;
import arc.graphics.*;
import arc.graphics.Texture.*;
import arc.graphics.gl.*;
import arc.util.*;
import mindustry.*;

/** Supersamples the world before the screen-space interface is drawn. */
public final class SuperGraphics implements Disposable{
    public static final String setting = "supergraphicsmode";

    private final int requestedScale;
    private FrameBuffer buffer;
    private Shader downsample;
    private int screenWidth, screenHeight;

    public SuperGraphics(int requestedScale){
        this.requestedScale = requestedScale;
    }

    public static int loadScale(){
        if(Core.settings.has("supergraphics")){
            if(!Core.settings.has(setting) && Core.settings.getBool("supergraphics", false)){
                Core.settings.put(setting, 1);
            }
            Core.settings.remove("supergraphics");
        }
        return switch(Core.settings.getInt(setting, 0)){
            case 1 -> 2;
            case 2 -> 4;
            default -> 1;
        };
    }

    /** False when the current window size requires a fallback to native resolution. */
    public boolean isActive(){
        return buffer != null;
    }

    public void draw(Runnable drawWorld){
        int width = Core.graphics.getBackBufferWidth(), height = Core.graphics.getBackBufferHeight();
        if(width != screenWidth || height != screenHeight){
            resize(width, height);
        }

        if(buffer == null){
            drawWorld.run();
            return;
        }

        buffer.begin();
        try{
            drawWorld.run();
        }finally{
            buffer.end();
        }

        Blending.disabled.apply();
        try{
            buffer.blit(buffer.getWidth() == screenWidth * 4 ? downsample : Shaders.screenspace);
        }finally{
            Blending.normal.apply();
        }
    }

    private void resize(int width, int height){
        disposeBuffer();
        screenWidth = width;
        screenHeight = height;
        if(width <= 0 || height <= 0) return;

        for(int scale = requestedScale; scale >= 2; scale /= 2){
            if(Math.max(width, height) > Vars.maxTextureSize / scale) continue;

            try{
                if(scale == 4 && downsample == null){
                    downsample = new Shaders.LoadShader("super-graphics", "screenspace"){
                        @Override
                        public void apply(){
                            setUniformf("u_texel", 1f / buffer.getWidth(), 1f / buffer.getHeight());
                        }
                    };
                }
                buffer = new FrameBuffer(width * scale, height * scale);
                buffer.getTexture().setFilter(TextureFilter.linear);
                return;
            }catch(RuntimeException error){
                disposeBuffer();
                Log.warn("Super Graphics: could not start @x rendering (@).", scale, error.getMessage());
            }
        }
    }

    @Override
    public void dispose(){
        disposeBuffer();
        if(downsample != null){
            downsample.dispose();
            downsample = null;
        }
    }

    private void disposeBuffer(){
        if(buffer != null){
            buffer.dispose();
            buffer = null;
        }
    }
}
