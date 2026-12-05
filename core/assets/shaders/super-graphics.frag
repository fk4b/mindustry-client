#define HIGHP

uniform sampler2D u_texture;
uniform vec2 u_texel;

varying vec2 v_texCoords;

void main(){
    // Each bilinear lookup averages a 2x2 quadrant of the 4x4 source footprint.
    gl_FragColor = 0.25 * (
        texture2D(u_texture, v_texCoords + u_texel * vec2(-1.0, -1.0)) +
        texture2D(u_texture, v_texCoords + u_texel * vec2( 1.0, -1.0)) +
        texture2D(u_texture, v_texCoords + u_texel * vec2(-1.0,  1.0)) +
        texture2D(u_texture, v_texCoords + u_texel * vec2( 1.0,  1.0))
    );
}
