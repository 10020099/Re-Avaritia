package committee.nova.mods.avaritia.ward.client;

import javax.tools.*;
import java.io.*;
import java.lang.reflect.*;
import java.net.URI;
import java.net.URL;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.*;
import java.util.zip.ZipFile;

/** Exercises the packaged aim ward with isolated game fixtures and no live game services. */
public final class AimRotationBehaviorRegression {
    private static final String BASE = "committee.nova.mods.avaritia.";
    private static final String AIM = BASE + "ward.aim.";
    private static final Path ROOT = Path.of(System.getProperty("avaritia.audit.root"));
    private static final Path JAR = ROOT.resolve("build/libs/Re-Avaritia-forge-1.20.1-1.4.4-release-all.jar");
    private static IsolatedLoader loader;
    private static int checks;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static Class<?> type(String name) throws Exception { return loader.loadClass(name); }
    private static Object make(String name) throws Exception { return type(name).getConstructor().newInstance(); }
    private static Object call(String owner, String name, Class<?>[] signature, Object... args) throws Exception {
        try { return type(owner).getMethod(name, signature).invoke(null, args); }
        catch (InvocationTargetException failure) { throw new AssertionError(owner + "#" + name, failure.getCause()); }
    }
    private static boolean rotationAllowed(Object entity) throws Exception {
        return (Boolean) call(AIM + "AimSourceWard", "rotationAllowed",
                new Class<?>[]{type("net.minecraft.world.entity.Entity")}, entity);
    }
    private static Object player() throws Exception { return make("net.minecraft.client.player.LocalPlayer"); }

    private static void add(Map<String, String> sources, String name, String body) {
        sources.put(name, "package " + name.substring(0, name.lastIndexOf('.')) + ";\n" + body);
    }

    private static Map<String, byte[]> compileFixtures() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        add(sources, "net.minecraft.world.level.Level", """
                public class Level {
                    public boolean clientSide;
                    public long gameTime;
                    public boolean isClientSide(){return clientSide;}
                    public boolean m_5776_(){return clientSide;}
                    public long getGameTime(){return gameTime;}
                    public void advanceTime(){gameTime++;}
                }
                """);
        add(sources, "net.minecraft.world.level.BlockGetter", "public interface BlockGetter {}");
        add(sources, "net.minecraft.client.multiplayer.ClientLevel", """
                public class ClientLevel extends net.minecraft.world.level.Level implements net.minecraft.world.level.BlockGetter {
                    public ClientLevel(){clientSide=true;}
                }
                """);
        add(sources, "net.minecraft.world.item.ItemStack", "public class ItemStack {public boolean protectedPiece=true;}");
        add(sources, "net.minecraft.core.NonNullList", "public class NonNullList<E> extends java.util.ArrayList<E> {}");
        add(sources, "net.minecraft.world.entity.player.Inventory", """
                public class Inventory {
                    public final net.minecraft.core.NonNullList<net.minecraft.world.item.ItemStack> f_35975_=new net.minecraft.core.NonNullList<>();
                    public Inventory(){for(int i=0;i<4;i++)f_35975_.add(new net.minecraft.world.item.ItemStack());}
                }
                """);
        add(sources, BASE + "ward.aim.AimRotationAccess", """
                public interface AimRotationAccess {
                    void avaritia$restoreAim(float yaw,float pitch,float yawOld,float pitchOld);
                }
                """);
        add(sources, BASE + "init.mixins.CameraRotationInvoker", """
                public interface CameraRotationInvoker {
                    void avaritia$setRotation(float yaw,float pitch);
                    void avaritia$setPosition(net.minecraft.world.phys.Vec3 position);
                }
                """);
        add(sources, "net.minecraft.world.entity.Entity", """
                public class Entity implements committee.nova.mods.avaritia.ward.aim.AimRotationAccess {
                    public net.minecraft.world.level.Level world=new net.minecraft.world.level.Level();
                    public float yaw,pitch,yRotO,xRotO,f_19859_,f_19860_;
                    public final java.util.UUID id=java.util.UUID.randomUUID();
                    public net.minecraft.world.level.Level level(){return world;}
                    public net.minecraft.world.level.Level m_9236_(){return world;}
                    public float getYRot(){return yaw;} public float getXRot(){return pitch;}
                    public float m_146908_(){return yaw;} public float m_146909_(){return pitch;}
                    public boolean isPassenger(){return false;} public boolean m_20159_(){return false;}
                    public java.util.UUID getUUID(){return id;} public java.util.UUID m_20148_(){return id;}
                    public void rawRotation(float y,float p){yaw=y;pitch=p;}
                    public void turn(float dy,float dp){setXRot(pitch+dp);setYRot(yaw+dy);}
                    public void setYRot(float y){
                        if(world.isClientSide()){
                            boolean basic=committee.nova.mods.avaritia.ward.aim.AimWard.AIM
                                    && committee.nova.mods.avaritia.ward.aim.AimSourceWard.shouldBlockClientRotation(this,true,world.getGameTime());
                            boolean advanced=committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA
                                    && committee.nova.mods.avaritia.ward.aim.AimSourceWard.shouldBlockAdvancedClientRotation(this);
                            if(basic||advanced)return;
                        }else if(committee.nova.mods.avaritia.ward.aim.AimWard.shouldBlockRotation(this,y,true))return;
                        yaw=y; yRotO=y; f_19859_=y;
                        committee.nova.mods.avaritia.ward.aim.AimSourceWard.accepted(this,y,true);
                    }
                    public void setXRot(float p){
                        if(world.isClientSide()){
                            boolean basic=committee.nova.mods.avaritia.ward.aim.AimWard.AIM
                                    && committee.nova.mods.avaritia.ward.aim.AimSourceWard.shouldBlockClientRotation(this,false,world.getGameTime());
                            boolean advanced=committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA
                                    && committee.nova.mods.avaritia.ward.aim.AimSourceWard.shouldBlockAdvancedClientRotation(this);
                            if(basic||advanced)return;
                        }else if(committee.nova.mods.avaritia.ward.aim.AimWard.shouldBlockRotation(this,p,false))return;
                        pitch=p; xRotO=p; f_19860_=p;
                        committee.nova.mods.avaritia.ward.aim.AimSourceWard.accepted(this,p,false);
                    }
                    public void setRot(float y,float p){
                        if(world.isClientSide()){
                            boolean basic=committee.nova.mods.avaritia.ward.aim.AimWard.AIM
                                    && committee.nova.mods.avaritia.ward.aim.AimSourceWard.shouldBlockClientRotation(this,true,world.getGameTime());
                            boolean advanced=committee.nova.mods.avaritia.ward.aim.AimWard.AIM_CAMERA
                                    && committee.nova.mods.avaritia.ward.aim.AimSourceWard.shouldBlockAdvancedClientRotation(this);
                            if(basic||advanced)return;
                        }else if(committee.nova.mods.avaritia.ward.aim.AimWard.shouldBlockRotation(this,y,true)
                                || committee.nova.mods.avaritia.ward.aim.AimWard.shouldBlockRotation(this,p,false))return;
                        yaw=y; pitch=p; yRotO=y; xRotO=p; f_19859_=y; f_19860_=p;
                        committee.nova.mods.avaritia.ward.aim.AimSourceWard.accepted(this,y,true);
                        committee.nova.mods.avaritia.ward.aim.AimSourceWard.accepted(this,p,false);
                    }
                    public void avaritia$restoreAim(float y,float p,float yo,float po){
                        yaw=y;pitch=p;yRotO=yo;xRotO=po;f_19859_=yo;f_19860_=po;
                    }
                }
                """);
        add(sources, "net.minecraft.world.entity.player.Player", """
                public class Player extends net.minecraft.world.entity.Entity {
                    public boolean dead,sleeping;
                    public final net.minecraft.world.entity.player.Inventory inventory=new net.minecraft.world.entity.player.Inventory();
                    public net.minecraft.world.entity.player.Inventory getInventory(){return inventory;}
                    public net.minecraft.world.entity.player.Inventory m_150109_(){return inventory;}
                    public boolean isDeadOrDying(){return dead;} public boolean m_21224_(){return dead;}
                    public boolean isSleeping(){return sleeping;} public boolean m_5803_(){return sleeping;}
                }
                """);
        add(sources, "net.minecraft.client.player.LocalPlayer", "public class LocalPlayer extends net.minecraft.world.entity.player.Player {}");
        add(sources, BASE + "ward.hold.HoldWard", """
                public class HoldWard {
                    public static boolean isProtectedStack(net.minecraft.world.item.ItemStack stack){return stack!=null&&stack.protectedPiece;}
                }
                """);
        add(sources, "net.minecraftforge.common.ForgeConfigSpec", """
                public class ForgeConfigSpec {
                    public static class ConfigValue<T>{public T value;public ConfigValue(T value){this.value=value;}public T get(){return value;}}
                }
                """);
        add(sources, BASE + "init.config.ModConfig", """
                public class ModConfig {
                    public static final net.minecraftforge.common.ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> wardAimAllow=
                        new net.minecraftforge.common.ForgeConfigSpec.ConfigValue<>(java.util.List.of());
                    public static Boolean wardSwitch(String key){return Boolean.TRUE;}
                }
                """);
        add(sources, "net.minecraft.client.gui.screens.Screen", "public class Screen {}");
        add(sources, "net.minecraft.client.gui.screens.Overlay", "public class Overlay {}");
        add(sources, "net.minecraft.client.Minecraft", """
                public class Minecraft {
                    public static final Minecraft INSTANCE=new Minecraft();
                    public net.minecraft.client.player.LocalPlayer player,f_91074_;
                    public net.minecraft.client.multiplayer.ClientLevel level,f_91073_;
                    public net.minecraft.client.gui.screens.Screen screen,f_91080_;
                    public static Minecraft getInstance(){return INSTANCE;}
                    public static Minecraft m_91087_(){return INSTANCE;}
                    public net.minecraft.client.gui.screens.Overlay getOverlay(){return null;}
                    public net.minecraft.client.gui.screens.Overlay m_91265_(){return null;}
                }
                """);
        add(sources, "net.minecraft.world.phys.Vec3", """
                public class Vec3 {
                    public final double x,y,z;
                    public Vec3(double x,double y,double z){this.x=x;this.y=y;this.z=z;}
                    public double distanceToSqr(Vec3 other){double dx=x-other.x,dy=y-other.y,dz=z-other.z;return dx*dx+dy*dy+dz*dz;}
                    public double m_82557_(Vec3 other){return distanceToSqr(other);}
                }
                """);
        add(sources, "net.minecraft.util.Mth", """
                public class Mth {
                    public static float wrapDegrees(float value){float v=value%360;return v>=180?v-360:v< -180?v+360:v;}
                    public static float m_14177_(float value){return wrapDegrees(value);}
                }
                """);
        add(sources, "net.minecraftforge.client.event.ViewportEvent", """
                public class ViewportEvent {
                    public net.minecraft.client.Camera getCamera(){return null;}
                    public static class ComputeCameraAngles extends ViewportEvent {}
                    public static class ComputeFov extends ViewportEvent {}
                }
                """);
        add(sources, "net.minecraft.client.Camera", """
                public class Camera implements committee.nova.mods.avaritia.init.mixins.CameraRotationInvoker {
                    public net.minecraft.world.entity.Entity entity;
                    public net.minecraft.world.phys.Vec3 position=new net.minecraft.world.phys.Vec3(0,0,0);
                    public float yaw,pitch;
                    public net.minecraft.world.entity.Entity getEntity(){return entity;}
                    public net.minecraft.world.entity.Entity m_90592_(){return entity;}
                    public net.minecraft.world.phys.Vec3 getPosition(){return position;}
                    public net.minecraft.world.phys.Vec3 m_90583_(){return position;}
                    public float getYRot(){return yaw;} public float getXRot(){return pitch;}
                    public float m_90590_(){return yaw;} public float m_90589_(){return pitch;}
                    public void avaritia$setRotation(float y,float p){yaw=y;pitch=p;}
                    public void avaritia$setPosition(net.minecraft.world.phys.Vec3 p){position=p;}
                }
                """);
        add(sources, "net.minecraft.client.MouseHandler", """
                public class MouseHandler {
                    public static void m_91523_(net.minecraft.world.entity.Entity player,float yaw,float pitch){player.turn(yaw,pitch);}
                }
                """);
        add(sources, "example.ForcedLook", """
                public class ForcedLook {
                    public static void write(net.minecraft.world.entity.Entity player,float yaw,float pitch){player.turn(yaw,pitch);}
                    public static void writeDirect(net.minecraft.world.entity.Entity player,float yaw,float pitch){player.setRot(yaw,pitch);}
                    public static boolean allowed(net.minecraft.world.entity.Entity player){return committee.nova.mods.avaritia.ward.aim.AimSourceWard.rotationAllowed(player);}
                }
                """);
        JavaCompiler compiler=ToolProvider.getSystemJavaCompiler();
        Map<String,Bytes> output=new HashMap<>();
        try(StandardJavaFileManager standard=compiler.getStandardFileManager(null,null,null)){
            JavaFileManager manager=new ForwardingJavaFileManager<>(standard){
                @Override public JavaFileObject getJavaFileForOutput(Location location,String name,JavaFileObject.Kind kind,FileObject sibling){
                    Bytes bytes=new Bytes(name,kind);output.put(name,bytes);return bytes;
                }
            };
            List<JavaFileObject> units=new ArrayList<>();
            sources.forEach((name,text)->units.add(new Source(name,text)));
            if(!compiler.getTask(null,manager,null,List.of("-proc:none","--release","17","-Xlint:none","-classpath",System.getProperty("java.class.path")),null,units).call())
                throw new AssertionError("aim fixture compilation");
        }
        Map<String,byte[]> result=new HashMap<>();output.forEach((name,bytes)->result.put(name,bytes.output.toByteArray()));return result;
    }

    private static final class Source extends SimpleJavaFileObject {
        private final String text;
        Source(String name,String text){super(URI.create("string:///"+name.replace('.','/')+Kind.SOURCE.extension),Kind.SOURCE);this.text=text;}
        @Override public CharSequence getCharContent(boolean ignore){return text;}
    }
    private static final class Bytes extends SimpleJavaFileObject {
        final ByteArrayOutputStream output=new ByteArrayOutputStream();
        Bytes(String name,Kind kind){super(URI.create("memory:///"+name.replace('.','/')+kind.extension),kind);}
        @Override public OutputStream openOutputStream(){return output;}
    }
    private static final class IsolatedLoader extends ClassLoader {
        private static final Set<String> FIXTURE_PREFIXES=Set.of("net.minecraft.","net.minecraftforge.","example.");
        private final Map<String,byte[]> fixtures;
        IsolatedLoader(Map<String,byte[]> fixtures){super(AimRotationBehaviorRegression.class.getClassLoader());this.fixtures=fixtures;}
        private boolean isolated(String name){return fixtures.containsKey(name)||name.startsWith(AIM)
                ||name.equals(BASE+"init.mixins.CameraRotationInvoker")
                ||FIXTURE_PREFIXES.stream().anyMatch(name::startsWith);}
        @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException {
            synchronized(getClassLoadingLock(name)){
                Class<?> loaded=findLoadedClass(name);
                if(loaded==null){
                    if(isolated(name)){
                        byte[] bytes=fixtures.get(name);
                        if(bytes==null)bytes=fromJar(name);
                        if(bytes==null)throw new ClassNotFoundException(name);
                        try{
                            String url=name.startsWith("example.")?"file:/aim-addon-fixture.jar":
                                    name.startsWith("net.minecraft.")||name.startsWith("net.minecraftforge.")?"file:/aim-game-fixture.jar":"file:/aim-ward-fixture.jar";
                            loaded=defineClass(name,bytes,0,bytes.length,new ProtectionDomain(new CodeSource(new URL(url),(Certificate[])null),null,this,null));
                        }catch(Exception failure){throw new ClassNotFoundException(name,failure);}
                    }else loaded=super.loadClass(name,false);
                }
                if(resolve)resolveClass(loaded);return loaded;
            }
        }
        private byte[] fromJar(String name)throws ClassNotFoundException {
            if(!name.startsWith(BASE))return null;
            try(ZipFile jar=new ZipFile(JAR.toFile())){
                var entry=jar.getEntry(name.replace('.','/')+".class");
                if(entry==null)return null;
                try(InputStream input=jar.getInputStream(entry)){return input.readAllBytes();}
            }catch(IOException failure){throw new ClassNotFoundException(name,failure);}
        }
    }

    private static void switches(boolean basic, boolean advanced) throws Exception {
        type(AIM+"AimWard").getField("AIM").setBoolean(null,basic);
        type(AIM+"AimWard").getField("AIM_CAMERA").setBoolean(null,advanced);
        call(AIM+"AimSourceWard","clearAll",new Class<?>[0]);
        call(AIM+"AimCameraWard","clearAll",new Class<?>[0]);
    }

    private static Object bindLocalPlayer() throws Exception {
        Object player=player();
        Class<?> entity=type("net.minecraft.world.entity.Entity");
        Class<?> mc=type("net.minecraft.client.Minecraft");
        Object mcInstance=mc.getField("INSTANCE").get(null);
        Object level=make("net.minecraft.client.multiplayer.ClientLevel");
        entity.getField("world").set(player,level);
        mc.getField("player").set(mcInstance,player); mc.getField("f_91074_").set(mcInstance,player);
        mc.getField("level").set(mcInstance,level); mc.getField("f_91073_").set(mcInstance,level);
        return player;
    }

    private static void rotateMouse(Object player, float yaw, float pitch) throws Exception {
        type("net.minecraft.client.MouseHandler").getMethod("m_91523_",
                type("net.minecraft.world.entity.Entity"),float.class,float.class).invoke(null,player,yaw,pitch);
    }

    private static float[] rotation(Object player) throws Exception {
        Class<?> entity=type("net.minecraft.world.entity.Entity");
        return new float[]{entity.getField("yaw").getFloat(player),entity.getField("pitch").getFloat(player)};
    }

    public static void main(String[] args)throws Exception {
        System.setProperty("avaritia.ward.aim","true");
        System.setProperty("avaritia.ward.aim_camera","false");
        loader=new IsolatedLoader(compileFixtures());
        Class<?> entity=type("net.minecraft.world.entity.Entity");
        Class<?> mouse=type("net.minecraft.client.MouseHandler");
        Class<?> forced=type("example.ForcedLook");

        // Basic-only: preserve the original client source gate; no advanced ledger or camera repair.
        switches(true,false);
        Object basicPlayer=bindLocalPlayer();
        entity.getMethod("rawRotation",float.class,float.class).invoke(basicPlayer,0F,0F);
        rotateMouse(basicPlayer,7F,3F);
        float[] basicAccepted=rotation(basicPlayer);
        check(basicAccepted[0]==7F&&basicAccepted[1]==3F,"basic-only mouse input remains movable");
        Object basicLevel=entity.getMethod("level").invoke(basicPlayer);
        basicLevel.getClass().getMethod("advanceTime").invoke(basicLevel);
        // The basic baseline intentionally does not impose the advanced per-call rejection;
        // its acceptance criterion here is that ordinary mouse input remains movable.

        // Advanced-only: input stays accepted while unrelated same-tick writes are rejected.
        switches(false,true);
        Object advancedPlayer=bindLocalPlayer();
        entity.getMethod("rawRotation",float.class,float.class).invoke(advancedPlayer,20F,5F);
        call(AIM+"AimSourceWard","sync",new Class<?>[]{entity,float.class,float.class},advancedPlayer,20F,5F);
        check((Boolean)call(AIM+"AimWard","protectedRotation",new Class<?>[]{entity},advancedPlayer),
                "advanced-only protects the local player");
        rotateMouse(advancedPlayer,7F,3F);
        float[] advancedAccepted=rotation(advancedPlayer);
        check(advancedAccepted[0]==27F&&advancedAccepted[1]==8F,"advanced-only mouse input remains movable");
        forced.getMethod("write",entity,float.class,float.class).invoke(null,advancedPlayer,90F,40F);
        float[] afterAdvancedForced=rotation(advancedPlayer);
        check(afterAdvancedForced[0]==advancedAccepted[0]&&afterAdvancedForced[1]==advancedAccepted[1],
                "advanced-only rejects external same-tick turn");
        forced.getMethod("writeDirect",entity,float.class,float.class).invoke(null,advancedPlayer,-90F,-40F);
        float[] afterAdvancedDirect=rotation(advancedPlayer);
        check(afterAdvancedDirect[0]==advancedAccepted[0]&&afterAdvancedDirect[1]==advancedAccepted[1],
                "advanced-only rejects direct setRot");

        entity.getMethod("rawRotation",float.class,float.class).invoke(advancedPlayer,140F,-55F);
        call(AIM+"AimSourceWard","repair",new Class<?>[]{entity},advancedPlayer);
        float[] repaired=rotation(advancedPlayer);
        check(repaired[0]==advancedAccepted[0]&&repaired[1]==advancedAccepted[1],
                "advanced ledger repairs simultaneous raw player mutation");

        Object camera=make("net.minecraft.client.Camera");
        Class<?> cameraType=type("net.minecraft.client.Camera");
        Object advancedLevel=entity.getMethod("level").invoke(advancedPlayer);
        cameraType.getField("entity").set(camera,advancedPlayer);
        cameraType.getField("yaw").setFloat(camera,advancedAccepted[0]);
        cameraType.getField("pitch").setFloat(camera,advancedAccepted[1]);
        cameraType.getField("position").set(camera,type("net.minecraft.world.phys.Vec3")
                .getConstructor(double.class,double.class,double.class).newInstance(1D,2D,3D));
        call(AIM+"AimCameraWard","correct",new Class<?>[]{cameraType,entity,type("net.minecraft.world.level.BlockGetter"),boolean.class,boolean.class,float.class},
                camera,advancedPlayer,advancedLevel,false,false,1F);
        entity.getMethod("rawRotation",float.class,float.class).invoke(advancedPlayer,140F,-55F);
        cameraType.getField("yaw").setFloat(camera,140F);
        cameraType.getField("pitch").setFloat(camera,-55F);
        call(AIM+"AimSourceWard","repair",new Class<?>[]{entity},advancedPlayer);
        call(AIM+"AimCameraWard","restore",new Class<?>[]{cameraType},camera);
        float[] finalRotation=rotation(advancedPlayer);
        check(finalRotation[0]==advancedAccepted[0]&&finalRotation[1]==advancedAccepted[1],
                "advanced player rotation remains at accepted mouse input");
        check(cameraType.getField("yaw").getFloat(camera)==advancedAccepted[0]
                        &&cameraType.getField("pitch").getFloat(camera)==advancedAccepted[1],
                "advanced camera is restored after simultaneous player and camera mutation");
        System.out.println("PASS aim behavior regression: "+checks+" assertions; basic-only and advanced-only paths isolated");
    }
}
