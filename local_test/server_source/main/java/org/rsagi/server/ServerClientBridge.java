package org.rsagi.server;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Real-client frame handshake. No HTTP waits or packet polling sleep on the game owner. */
public final class ServerClientBridge {
    private record Envelope(Object listener,Object packet,String method) {}
    private static final Set<String> ALLOWED=Set.of(
        "handlePlayerInput","handleMoveVehicle","handleAcceptTeleportPacket","handleAcceptPlayerLoad",
        "handleRecipeBookSeenRecipePacket","handleBundleItemSelectedPacket","handleRecipeBookChangeSettingsPacket",
        "handleSeenAdvancements","handleRenameItem","handleSetBeaconPacket","handleSelectTrade",
        "handleMovePlayer","handlePlayerAction","handleUseItemOn","handleUseItem","handlePaddleBoat",
        "handleSetCarriedItem","handleChat","handleChatAck","handlePunch","handlePlayerCommand",
        "handleAttack","handleInteract","handleClientCommand","handleContainerClose","handleContainerClick",
        "handlePlaceRecipe","handleContainerButtonClick","handleSignUpdate","handleClientInformation",
        "handleChatSessionUpdate","handleChunkBatchReceived","handleClientTickEnd","handlePong");
    private static final Set<String> DEFERRED_CONTROL=Set.of("handleAcceptTeleportPacket","handleAcceptPlayerLoad",
        "handleChunkBatchReceived","handlePong","handleChatAck","handleSeenAdvancements","handleClientInformation");
    private static final Map<String,Lane> LANES=new TreeMap<>();
    private static final Map<UUID,Lane> ACTORS=new HashMap<>();
    private static final AtomicReference<String> FAULT=new AtomicReference<>();
    private static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private static volatile boolean enabled,inFlight;
    private static boolean replaying,released;
    private static long generation,startedNanos,frames,packets,boundaryStarted;
    private static List<String> executionOrder=List.of();
    private static Map<String,Map<String,String>> pendingActions=Map.of();
    private static final class Lane {
        final String configuredTeam,token;
        final URI endpoint;
        final ThreadPoolExecutor io;
        final ArrayDeque<Envelope> queue=new ArrayDeque<>();
        UUID actor;
        Object listener;
        String team;
        Future<?> task;
        CompletableFuture<Void> completion;
        int boundaryId;
        boolean boundaryAcknowledged;
        long frames,packets;
        Lane(String team,URI endpoint,String token) {
            this.configuredTeam=team;this.team=team;this.endpoint=endpoint;this.token=token;
            io=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(4),r->{
                Thread t=new Thread(r,"rsagi-native-frame-"+(team.isEmpty()?"legacy":team));t.setDaemon(true);return t;
            },new ThreadPoolExecutor.AbortPolicy());
        }
    }
    public static synchronized ServerClientBridge createIfConfigured(Properties properties,Path directory)throws Exception{
        if(enabled)throw new IllegalStateException("CLIENT_BRIDGE_ALREADY_CONFIGURED");
        String configured=properties.getProperty("client.teams","").strip();
        String legacy=properties.getProperty("client.control.url","").strip();
        Map<String,Lane> prepared=new TreeMap<>();
        if(properties.containsKey("client.teams")) {
            if(configured.isEmpty()||!legacy.isEmpty()||properties.containsKey("client.token.file"))throw new IllegalArgumentException("Invalid or mixed client lane configuration");
            String[] teams=configured.split(",",-1);
            if(teams.length>16)throw new IllegalArgumentException("Too many client lanes");
            for(String raw:teams){
                String team=raw.strip();
                if(!team.matches("[A-Za-z0-9_.-]{1,64}")||prepared.containsKey(team))throw new IllegalArgumentException("Invalid or duplicate client team");
                prepared.put(team,readLane(team,"client."+team+".",properties,directory));
            }
        }else if(!legacy.isEmpty())prepared.put("",readLane("","client.",properties,directory));
        else {
            if(properties.stringPropertyNames().stream().anyMatch(k->k.startsWith("client.")))throw new IllegalArgumentException("Client lane roster or endpoint missing");
            return null;
        }
        if(prepared.values().stream().map(l->l.endpoint).distinct().count()!=prepared.size())throw new IllegalArgumentException("Client lanes require distinct control endpoints");
        LANES.putAll(prepared);enabled=true;return new ServerClientBridge();
    }
    private static Lane readLane(String team,String prefix,Properties properties,Path directory)throws Exception{
        String url=Objects.requireNonNull(properties.getProperty(prefix+"control.url"),"Missing client endpoint").strip();
        URI endpoint=URI.create(url);
        if(!Set.of("http","https").contains(endpoint.getScheme())||endpoint.getHost()==null||endpoint.getUserInfo()!=null||endpoint.getQuery()!=null||endpoint.getFragment()!=null)throw new IllegalArgumentException("Plain client control URL required");
        Path secret=Path.of(Objects.requireNonNull(properties.getProperty(prefix+"token.file"),"Missing client token file"));
        if(!secret.isAbsolute())secret=directory.resolve(secret);
        String token=Files.readString(secret).strip();
        if(!token.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid client pairing token file");
        return new Lane(team,endpoint,token);
    }
    static synchronized void prepare(Map<String,Map<String,String>> actions,List<String> order){
        if(!new HashSet<>(order).equals(new HashSet<>(ACTORS.values().stream().map(l->l.team).toList()))||order.size()!=LANES.size())throw new IllegalArgumentException("CLIENT_EXECUTION_ORDER_MISMATCH");
        pendingActions=Map.copyOf(actions);executionOrder=List.copyOf(order);
    }
    static boolean enabled(){return enabled;}
    static synchronized void arm(Map<String,UUID> roster,Map<UUID,net.minecraft.server.network.ServerGamePacketListenerImpl> listeners){
        if(!enabled)return;
        boolean legacy=LANES.size()==1&&LANES.containsKey("");
        if((legacy&&roster.size()!=1)||(!legacy&&!LANES.keySet().equals(roster.keySet())))throw new IllegalArgumentException("CLIENT_LANE_ROSTER_MISMATCH");
        if(new HashSet<>(roster.values()).size()!=roster.size()||!listeners.keySet().equals(new HashSet<>(roster.values())))throw new IllegalArgumentException("CLIENT_LANE_SESSION_MISMATCH");
        for(var entry:roster.entrySet())Objects.requireNonNull(listeners.get(entry.getValue()),"Missing client listener");
        generation++;released=false;inFlight=false;ACTORS.clear();FAULT.set(null);frames=packets=0;
        for(var entry:roster.entrySet()){
            Lane lane=legacy?LANES.get(""):LANES.get(entry.getKey());
            lane.team=entry.getKey();lane.actor=entry.getValue();lane.listener=listeners.get(lane.actor);
            lane.queue.clear();lane.frames=lane.packets=0;lane.completion=null;lane.task=null;lane.boundaryAcknowledged=false;ACTORS.put(lane.actor,lane);
        }
        executionOrder=roster.keySet().stream().sorted().toList();
    }
    static synchronized boolean capture(Object listener,Object packet,String method){
        if(replaying&&Thread.currentThread()==ServerGate.ownerThread())return true;
        if(!ALLOWED.contains(method))return false;
        try{
            Object player=listener.getClass().getMethod("getPlayer").invoke(listener);
            UUID identity=(UUID)player.getClass().getMethod("getUUID").invoke(player);
            Lane lane=ACTORS.get(identity);
            if(lane==null||released)return false;
            if(method.equals("handlePong")&&((Number)packet.getClass().getMethod("getId").invoke(packet)).intValue()==lane.boundaryId){lane.boundaryAcknowledged=true;return false;}
            if(!inFlight&&!DEFERRED_CONTROL.contains(method))return false;
            if(lane.queue.size()>=1024){FAULT.compareAndSet(null,"NATIVE_PACKET_QUEUE_FULL:"+lane.team);return false;}
            lane.queue.addLast(new Envelope(listener,packet,method));return false;
        }catch(Exception ex){FAULT.compareAndSet(null,"NATIVE_PACKET_IDENTITY_FAILED");return false;}
    }
    static synchronized boolean readyForFrame(boolean firstFrame){
        String fault=FAULT.get();if(fault!=null)throw new IllegalStateException(fault);
        if(released)throw new IllegalStateException("CLIENT_BRIDGE_RELEASED");
        if(!inFlight){
            inFlight=true;startedNanos=System.nanoTime();long epoch=generation;
            for(Lane lane:LANES.values()){
                Map<String,String> action=new HashMap<>(pendingActions.getOrDefault(lane.team,Map.of("action","WAIT")));
                CompletableFuture<Void> completion=new CompletableFuture<>();lane.completion=completion;
                lane.task=lane.io.submit(()->{
                    try{
                        if(firstFrame){
                            Map<String,String> input=new HashMap<>(action);input.put("op","input");input.put("type",action.getOrDefault("action","WAIT"));input.putIfAbsent("why","Authorized native frame wait.");
                            call(lane,input,epoch);
                        }
                        call(lane,Map.of("op","tick","count","1"),epoch);
                        completion.complete(null);
                    }catch(Exception failure){completion.completeExceptionally(failure);}
                });
            }
        }
        if(System.nanoTime()-startedNanos>Duration.ofSeconds(20).toNanos())throw new IllegalStateException("NATIVE_FRAME_DEADLINE");
        boolean ready=true;
        for(Lane lane:LANES.values()){
            if(!lane.completion.isDone()){ready=false;continue;}
            if(lane.completion.isCompletedExceptionally())throw new IllegalStateException("NATIVE_CLIENT_CONTROL_FAILED:"+lane.team);
            if(lane.queue.stream().noneMatch(e->e.method().equals("handleClientTickEnd")))ready=false;
        }
        return ready;
    }
    static void replay()throws Exception{
        List<Envelope> batch=new ArrayList<>();
        synchronized(ServerClientBridge.class){
            for(String team:executionOrder){
                Lane lane=LANES.values().stream().filter(l->l.team.equals(team)).findFirst().orElseThrow();
                Envelope e;int count=0;
                do{e=Objects.requireNonNull(lane.queue.pollFirst(),"MISSING_CLIENT_TICK_END:"+team);batch.add(e);count++;}while(!e.method().equals("handleClientTickEnd"));
                lane.packets+=count;
            }
        }
        replaying=true;
        try{
            for(Envelope e:batch){
                var method=Arrays.stream(e.listener().getClass().getMethods()).filter(m->m.getName().equals(e.method())&&m.getParameterCount()==1&&m.getParameterTypes()[0].isInstance(e.packet())).findFirst().orElseThrow();
                try{method.invoke(e.listener(),e.packet());}catch(java.lang.reflect.InvocationTargetException ex){throw new IllegalStateException("NATIVE_PACKET_REPLAY_FAILED:"+e.method(),ex.getCause());}
            }
            packets+=batch.size();
        }finally{replaying=false;}
    }
    static synchronized void completeFrame(){
        frames++;inFlight=false;
        for(Lane lane:LANES.values()){
            lane.frames++;lane.completion=null;lane.task=null;
            if(lane.queue.stream().anyMatch(e->e.method().equals("handleClientTickEnd")))FAULT.compareAndSet(null,"EXTRA_CLIENT_TICK_END:"+lane.team);
        }
    }
    static boolean replaying(){return replaying&&Thread.currentThread()==ServerGate.ownerThread();}
    static synchronized void boundary()throws Exception{
        if(!enabled)return;
        boundaryStarted=System.nanoTime();
        for(Lane lane:LANES.values()){
            lane.boundaryId=new java.security.SecureRandom().nextInt();lane.boundaryAcknowledged=false;
            ClassLoader loader=lane.listener.getClass().getClassLoader();
            Class<?> packet=Class.forName("net.minecraft.network.protocol.common.ClientboundPingPacket",false,loader);
            Class<?> base=Class.forName("net.minecraft.network.protocol.Packet",false,loader);
            lane.listener.getClass().getMethod("send",base).invoke(lane.listener,packet.getConstructor(int.class).newInstance(lane.boundaryId));
        }
    }
    static synchronized boolean boundaryReady(){return !enabled||(!released&&!ACTORS.isEmpty()&&LANES.values().stream().allMatch(l->l.boundaryAcknowledged));}
    static void requireBoundary(){if(!boundaryReady())throw new IllegalStateException("CLIENT_BOUNDARY_NOT_ACKNOWLEDGED");}
    static void checkBoundaryDeadline(){String fault=FAULT.get();if(fault!=null)throw new IllegalStateException(fault);if(enabled&&!boundaryReady()&&System.nanoTime()-boundaryStarted>Duration.ofSeconds(20).toNanos())throw new IllegalStateException("CLIENT_BOUNDARY_ACK_DEADLINE");}
    static synchronized void release(){
        if(!enabled||released)return;
        released=true;generation++;inFlight=false;
        for(Lane lane:LANES.values()){
            if(lane.task!=null)lane.task.cancel(true);
            lane.io.getQueue().clear();lane.queue.clear();
            lane.io.execute(()->{try{call(lane,Map.of("op","release"),-1);}catch(Exception ignored){}});
        }
    }
    static synchronized Map<String,Object> status(){
        Map<String,Object> lanes=new TreeMap<>();
        for(Lane lane:LANES.values())lanes.put(lane.team,Map.of("actor",Objects.toString(lane.actor,""),"completedClientFrames",lane.frames,"replayedPackets",lane.packets,"queuedPackets",lane.queue.size(),"controlComplete",lane.completion!=null&&lane.completion.isDone(),"boundaryAcknowledged",lane.boundaryAcknowledged));
        return Map.of("enabled",enabled,"frameInFlight",inFlight,"completedClientFrames",frames,"replayedPackets",packets,"queuedPackets",LANES.values().stream().mapToInt(l->l.queue.size()).sum(),"fault",Objects.toString(FAULT.get(),""),"boundaryAcknowledged",boundaryReady(),"lanes",lanes,"released",released,"executionOrder",executionOrder);
    }
    private static void call(Lane lane,Map<String,String> fields,long epoch){
        synchronized(ServerClientBridge.class){if(epoch>=0&&(generation!=epoch||released))throw new CancellationException("Stale native frame");}
        String body=fields.entrySet().stream().map(e->URLEncoder.encode(e.getKey(),StandardCharsets.UTF_8)+"="+URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8)).collect(java.util.stream.Collectors.joining("&"));
        HttpRequest request=HttpRequest.newBuilder(lane.endpoint).timeout(Duration.ofSeconds(17)).header("Authorization","Bearer "+lane.token).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build();
        try{
            var response=HTTP.send(request,HttpResponse.BodyHandlers.ofString());
            // Never include client responses: a peer can echo credentials or private action content.
            if(response.statusCode()!=200||!response.body().contains("\"ok\":true"))throw new IllegalStateException("NATIVE_CLIENT_CONTROL_FAILED:"+lane.team+":"+response.statusCode());
        }catch(Exception ex){throw new CompletionException(ex);}
    }
}
