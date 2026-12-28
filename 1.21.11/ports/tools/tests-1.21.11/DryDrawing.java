/**
 * Waits for the graphics card where there is no OpenGL, as with mods that draw with Vulkan. If that goes wrong there's no error to catch: Java
 * is gone on the spot, and the last line is never printed. Only for 1.21.11, the newer versions leave this to the game.
 */
public class DryDrawing {
    public static void main(String[] args) throws Exception {
        Class.forName("com.studiobing.retake.state.Access").getMethod("finishDrawing").invoke(null);
        System.out.println("DRYDRAWING 0 wrong of 1");
    }
}
