package one.tv

import android.content.Context
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Read-only TCL EIT collection; never retunes or changes vendor settings. */
class TclNativeEpgProbe {
    private val worker=ScheduledThreadPoolExecutor(1) { task ->
        Thread(task,"OneEpgNative").apply { isDaemon=true }
    }.apply { removeOnCancelPolicy=true }
    private val generation=AtomicLong()
    private var activeId:Long?=null
    private var pending:ScheduledFuture<*>?=null
    private var lastSweep=0L
    private data class Target(val input:String,val id:Long,val name:String){
        val key get()="tdt/$input/$id"
    }
    private data class NativeChannel(val index:Int,val name:String,val locked:Boolean)

    @Synchronized fun schedule(context:Context,input:String,id:Long,name:String,serviceId:Int){
        if(worker.isShutdown || !input.startsWith("com.tcl.tvinput/") || name.isBlank())return
        if(activeId==id)return
        cancel()
        activeId=id
        Log.i(TAG,"Scheduled "+name+" androidId="+id+" serviceId="+serviceId)
        queue(context.applicationContext,Target(input,id,name),generation.get(),1,5)
    }

    @Synchronized private fun queue(context:Context,target:Target,token:Long,attempt:Int,delay:Long){
        if(worker.isShutdown || !active(token))return
        pending=worker.schedule({
            if(active(token)){
                val result=read(context,target,token)
                if(result!=STOP && active(token)){
                    if(result==EMPTY && attempt==1)queue(context,target,token,2,13)
                    else queue(context,target,token,1,600)
                }
            }
        },delay,TimeUnit.SECONDS)
    }

    @Synchronized fun cancel(){
        generation.incrementAndGet()
        pending?.cancel(false);pending=null;activeId=null
    }
    @Synchronized fun close(){cancel();worker.shutdown()}
    private fun active(token:Long)=generation.get()==token

    private fun read(context:Context,target:Target,token:Long):Int {
        try {
            if(!active(token))return STOP
            val catalog=Catalog.open(context)
            if(!NativeGuideStore.wantsRead(catalog))return STOP
            val channels=manager(context,"TTvChannelManager")
            val current=channels.javaClass.getMethod("getCurrentProgramInfo").invoke(channels)
                ?.let(::nativeChannel)?:return EMPTY
            if(!active(token))return STOP
            if(!sameName(current.name,target.name) || current.index<0 || current.locked){
                Log.i(TAG,"Current native channel not verified: "+current.name)
                return EMPTY
            }
            val epg=manager(context,"TTvEpgManager")
            val now=System.currentTimeMillis()
            val events=events(epg,current.index,now,token,true)
            if(!active(token))return STOP
            val saved=NativeGuideStore.save(catalog,listOf(NativeStation(target.key,target.name,events)),now)
            Log.i(TAG,"Imported "+saved+" programmes for "+target.name+" index="+current.index)

            // Optional passive lookup of cached EIT for other channels. Never
            // assume an Android channel id or service id equals a TCL index.
            if(active(token) && now-lastSweep>=30*60_000L){
                lastSweep=now
                try { sweep(context,catalog,channels,epg,target,current,now,token) }
                catch(e:Exception){Log.w(TAG,"Passive EPG sweep unavailable: "+root(e).javaClass.simpleName)}
                catch(e:LinkageError){Log.w(TAG,"Passive EPG API unavailable")}
            }
            return if(saved>0)OK else EMPTY
        }catch(e:Exception){
            Log.w(TAG,"Native EPG stopped: "+root(e).javaClass.simpleName+" "+clean(root(e).message.orEmpty(),200))
            return STOP
        }catch(e:LinkageError){
            Log.w(TAG,"Native EPG library unavailable")
            return STOP
        }
    }

    private fun sweep(context:Context,catalog:Catalog,channels:Any,epg:Any,target:Target,
                      current:NativeChannel,now:Long,token:Long){
        if(!active(token) || !NativeGuideStore.wantsRead(catalog))return
        val listMethod=channels.javaClass.methods.firstOrNull {
            it.name=="getChannelList" && it.parameterTypes.size==1 && it.parameterTypes[0].isEnum
        }?:return
        val all=listMethod.parameterTypes[0].enumConstants.firstOrNull {
            (it as Enum<*>).name=="EN_CHANNEL_ALL_COMPLETE"
        }?:return
        val native=asList(listMethod.invoke(channels,all)).take(1000).mapNotNull {
            try { it?.let(::nativeChannel) }catch(_:Exception){null}
        }
        val byName=native.groupBy { nameKey(it.name) }
        val stationList=Channels.load(context).filter { it.input==target.input && it.service==Channels.Service.TV }
        val unique=stationList.groupBy { nameKey(it.name) }
        val deadline=android.os.SystemClock.elapsedRealtime()+12_000L
        val collected=mutableListOf<NativeStation>()
        for(channel in stationList.take(250)){
            if(!active(token)||android.os.SystemClock.elapsedRealtime()>deadline)break
            if(channel.id==target.id)continue
            val key=nameKey(channel.name)
            if(key.isBlank()||unique[key]?.size!=1)continue
            val match=byName[key]?.singleOrNull()?:continue
            if(match.locked||match.index<0||match.index==current.index)continue
            val programs=events(epg,match.index,now,token,false)
            if(programs.isNotEmpty())collected.add(NativeStation(
                Target(channel.input,channel.id,channel.name).key,channel.name,programs))
        }
        if(active(token)){
            val count=NativeGuideStore.save(catalog,collected,now)
            Log.i(TAG,"Passive native EPG: "+collected.size+" channels, "+count+" programmes")
        }
    }

    private fun events(epg:Any,index:Int,now:Long,token:Long,includeCurrent:Boolean):List<NativeProgramme>{
        val type=epg.javaClass
        val result=mutableListOf<NativeProgramme>()
        if(includeCurrent && active(token)){
            val pf=sequenceOf("getPresentFollowingEventInfoEx","getPresentFollowingEventInfo").mapNotNull { name ->
                type.methods.firstOrNull { it.name==name && it.parameterTypes.size==3 &&
                    it.parameterTypes[0]==java.lang.Integer.TYPE && it.parameterTypes[1]==java.lang.Boolean.TYPE &&
                    it.parameterTypes[2].isEnum }
            }.firstOrNull()
            val detail=pf?.parameterTypes?.get(2)?.enumConstants?.firstOrNull { (it as Enum<*>).name=="EN_TCL_DETAIL" }
            if(pf!=null && detail!=null)for(present in listOf(true,false)){
                if(!active(token))return emptyList()
                val event=pf.invoke(epg,index,present,detail)?.let { field(it,"epgEventInfo") }
                programme(event,index,now)?.let(result::add)
            }
        }
        if(!active(token))return emptyList()
        val from=now-2*HOUR
        val to=now+24*HOUR
        val count=(type.getMethod("getEventCount",java.lang.Integer.TYPE,java.lang.Long.TYPE,java.lang.Long.TYPE)
            .invoke(epg,index,from,to) as Number).toInt()
        if(count>0 && active(token)){
            val args=arrayOf(java.lang.Integer.TYPE,java.lang.Long.TYPE,java.lang.Long.TYPE,java.lang.Integer.TYPE)
            val method=try { type.getMethod("getEventInfoEx",*args) }
                catch(_:NoSuchMethodException){type.getMethod("getEventInfo",*args)}
            for(event in asList(method.invoke(epg,index,from,to,count.coerceAtMost(256))).take(256)){
                if(!active(token))return emptyList()
                programme(event,index,now)?.let(result::add)
            }
        }
        return result.distinctBy { it.start }.sortedBy { it.start }
    }
    private fun programme(event:Any?,index:Int,now:Long):NativeProgramme?{
        if(event==null || number(event,"channelIndex").toInt()!=index)return null
        val start=number(event,"startTime").toLong()
        val end=number(event,"endTime").toLong()
        val title=clean(field(event,"name") as? String?: "",250)
        val desc=clean(field(event,"description") as? String?: "",3000)
        return if(title.isNotBlank()&&validInterval(start,end,now))NativeProgramme(start,end,title,desc) else null
    }
    private fun nativeChannel(value:Any)=NativeChannel(number(value,"index").toInt(),
        field(value,"programName") as? String?: "",field(value,"isLock")!=false)
    private fun asList(result:Any?):List<*> = when(result){
        is Array<*>->result.asList()
        is Iterable<*>->result.toList()
        else->emptyList<Any>()
    }
    private fun manager(context:Context,name:String):Any {
        val type=Class.forName("com.tcl.tvmanager."+name,false,context.classLoader)
        return requireNotNull(type.getMethod("getInstance",Context::class.java).invoke(null,context))
    }
    private fun field(value:Any,name:String)=value.javaClass.getField(name).get(value)
    private fun number(value:Any,name:String)=field(value,name) as Number
    private fun root(e:Exception)=(e as? InvocationTargetException)?.targetException?:e

    companion object{
        private const val TAG="OneEpgNative"
        private const val HOUR=3_600_000L
        private const val OK=1
        private const val EMPTY=0
        private const val STOP=-1
        internal fun nameKey(name:String)=Normalizer.normalize(name,Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"),"")
        internal fun sameName(first:String,second:String):Boolean {
            val a=nameKey(first);val b=nameKey(second)
            return a.isNotBlank() && a==b
        }
        internal fun validInterval(start:Long,end:Long,now:Long)=
            start>=now-48*HOUR&&start<=now+48*HOUR&&end>start&&end<=now+72*HOUR
        private fun clean(value:String,limit:Int)=value.replace(Regex("[\\p{Cntrl}]+")," ").trim().take(limit)
    }
}
