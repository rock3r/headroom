CXXFLAGS += -std=c++17 -O2 -Wall -Wextra -Werror
sim: main.cpp dial.h tiles.h feed.h motion.h scene.h device.h firmware/faces.bin
	$(CXX) $(CXXFLAGS) main.cpp $$(pkg-config --cflags --libs sdl3 freetype2) -o $@
test: test.cpp dial.h tiles.h
	$(CXX) $(CXXFLAGS) test.cpp -o $@
.PHONY: check run movie
check: test sim
	./test
	./sim --stats
run: sim
	./sim
movie: sim
	./sim --movie | ffmpeg -loglevel error -y -f rawvideo -pixel_format rgb565le -video_size 466x466 -framerate 30 -i - -pix_fmt yuv420p -crf 15 preview.mp4

device_test: device_test.cpp device.h dial.h
	$(CXX) $(CXXFLAGS) device_test.cpp -o $@
check: device-check
.PHONY: device-check
device-check: device_test
	./device_test

firmware/faces.bin: atlas.py ../core/designsystem/src/main/res/font/google_sans_flex.ttf
	python3 atlas.py
.PHONY: setup-check
setup-check:
	python3 -m unittest test_setup test_release
expressive_test: expressive_test.cpp feed.h
	$(CXX) $(CXXFLAGS) expressive_test.cpp -o $@
check: expressive-check setup-check
.PHONY: expressive-check
expressive-check: expressive_test
	./expressive_test
.PHONY: firmware
firmware: firmware/faces.bin
	cd firmware && uvx --from platformio pio run

motion_test: motion_test.cpp motion.h device.h dial.h
	$(CXX) $(CXXFLAGS) motion_test.cpp -o $@
.PHONY: motion-check
motion-check: motion_test
	./motion_test
check: motion-check

replay: replay.cpp scene.h feed.h motion.h device.h dial.h firmware/faces.bin
	$(CXX) $(CXXFLAGS) replay.cpp -o $@
.PHONY: replay-check motion
replay-check: replay
	./replay
check: replay-check
motion: replay-check
	./replay movie | ffmpeg -loglevel error -y -f rawvideo -pixel_format rgb565le -video_size 466x466 -framerate 60 -i - -pix_fmt yuv420p -crf 15 motion.mp4

JSON_INCLUDE = firmware/.pio/libdeps/dial/ArduinoJson/src
$(JSON_INCLUDE)/ArduinoJson.h:
	cd firmware && uvx --from platformio pio pkg install
hub_test: hub_test.cpp hub.h feed.h $(JSON_INCLUDE)/ArduinoJson.h
	$(CXX) $(CXXFLAGS) -I$(JSON_INCLUDE) hub_test.cpp -o $@
.PHONY: hub-check
hub-check: hub_test
	./hub_test
check: hub-check

access_test: access_test.cpp access.h $(JSON_INCLUDE)/ArduinoJson.h
	$(CXX) $(CXXFLAGS) -I$(JSON_INCLUDE) access_test.cpp -o $@
.PHONY: access-check
access-check: access_test
	./access_test
check: access-check

storage_test: storage_test.cpp storage.h
	$(CXX) $(CXXFLAGS) storage_test.cpp -o $@
.PHONY: storage-check
storage-check: storage_test
	./storage_test
check: storage-check

.PHONY: screenshots
screenshots: replay
	mkdir -p ../docs/screenshots/desk
	./replay movie | ffmpeg -loglevel error -y -f rawvideo -pixel_format rgb565le -video_size 466x466 -framerate 60 -i - \
	  -vf "select='eq(n,10)+eq(n,145)+eq(n,339)',format=rgba,geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='255*clip(233.5-hypot(X-232.5,Y-232.5),0,1)'" \
	  -fps_mode passthrough ../docs/screenshots/desk/dial-%d.png
