public class DryScreen {
    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap(); com.studiobing.retake.copy.ScreenRules.add();
        ScreenTest.run();
    }
}
