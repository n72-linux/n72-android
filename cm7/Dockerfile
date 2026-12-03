FROM ubuntu:14.04

ENV DEBIAN_FRONTEND=noninteractive

RUN dpkg --add-architecture i386 \
    && apt-get update -qq \
    && apt-get install -y --no-install-recommends \
        bc \
        build-essential \
        ca-certificates \
        ccache \
        cpio \
        curl \
        file \
        flex \
        g++-4.4 \
        g++-4.4-multilib \
        gcc-4.4 \
        gcc-4.4-multilib \
        gcc-multilib \
        g++-multilib \
        gperf \
        lib32ncurses5-dev \
        lib32readline-gplv2-dev \
        lib32z1-dev \
        libc6-dev-i386 \
        libgl1-mesa-dev \
        libx11-dev:i386 \
        libxml2-utils \
        m4 \
        make \
        openjdk-6-jdk \
        python2.7 \
        schedtool \
        unzip \
        xsltproc \
        zip \
        zlib1g-dev \
    && rm -rf /var/lib/apt/lists/*

# Gingerbread grammars use YYPARSE_PARAM (removed in Bison 3.0+)
RUN mkdir -p /tmp/bison-build && cd /tmp/bison-build \
    && (curl -fsSL https://ftp.gnu.org/gnu/bison/bison-2.7.1.tar.gz -o bison.tar.gz \
        || curl -fsSL https://mirrors.kernel.org/gnu/bison/bison-2.7.1.tar.gz -o bison.tar.gz) \
    && tar -xzf bison.tar.gz \
    && cd bison-2.7.1 \
    && ./configure --prefix=/usr/local \
    && make -j"$(nproc)" \
    && make install \
    && rm -rf /tmp/bison-build

RUN ln -sf /usr/bin/gcc-4.4 /usr/bin/gcc \
    && ln -sf /usr/bin/g++-4.4 /usr/bin/g++ \
    && ln -sf /usr/bin/python2.7 /usr/bin/python \
    && ln -sf /usr/bin/python2.7 /usr/bin/python2 \
    && ln -sf /usr/lib/jvm/java-6-openjdk-amd64/bin/java /usr/bin/java \
    && ln -sf /usr/lib/jvm/java-6-openjdk-amd64/bin/javac /usr/bin/javac \
    && ln -sf /usr/lib/jvm/java-6-openjdk-amd64/bin/jar /usr/bin/jar \
    && ln -sf /usr/lib/jvm/java-6-openjdk-amd64/bin/javadoc /usr/bin/javadoc \
    && ([ -e /usr/include/asm ] || ln -s /usr/include/x86_64-linux-gnu/asm /usr/include/asm) \
    && ([ -e /usr/include/zconf.h ] || ln -s /usr/include/x86_64-linux-gnu/zconf.h /usr/include/zconf.h) \
    && printf '#include <errno.h>\n#include <zlib.h>\n' | gcc -m32 -x c -c - -o /dev/null \
    && printf '#include <zlib.h>\nint main(void){return zlibVersion()==0;}\n' | gcc -m32 -x c - -lz -o /tmp/zlib32-test && rm -f /tmp/zlib32-test \
    && printf '#include <iostream>\n#include <errno.h>\n' | g++ -m32 -x c++ -c - -o /dev/null

ENV JAVA_HOME=/usr/lib/jvm/java-6-openjdk-amd64
ENV PATH=/usr/local/bin:/usr/lib/jvm/java-6-openjdk-amd64/bin:/usr/local/sbin:/usr/sbin:/usr/bin:/sbin:/bin
ENV USE_CCACHE=1

WORKDIR /cm7
