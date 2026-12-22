# What timing.sh and desktop_timing_once.sh both start the client with.
timing_options=(
    --size 1920x1080 --max-fps 260
    --setting rayTracing.enabled=true --setting 'globalIllumination.mode="ray_traced"'
    --jvm-arg=-XX:FlightRecorderOptions:stackdepth=128
    --jvm-arg='-XX:StartFlightRecording:filename=timing.jfr,settings=profile,maxsize=2g,jdk.CPUTimeSample#enabled=true,jdk.CPUTimeSample#throttle=2ms,jdk.ExecutionSample#enabled=false,jdk.NativeMethodSample#enabled=false,jdk.ObjectAllocationSample#throttle=1000/s'
)
